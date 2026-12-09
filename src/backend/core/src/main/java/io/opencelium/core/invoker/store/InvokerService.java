package io.opencelium.core.invoker.store;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.invoker.CheckError;
import io.opencelium.core.invoker.CheckErrorCode;
import io.opencelium.core.invoker.CheckResult;
import io.opencelium.core.invoker.InvokerConfig;
import io.opencelium.core.invoker.InvokerError;
import io.opencelium.core.invoker.UploadRefusedException;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.upload.InvokerFile;

/**
 * The invokers of an OpenCelium user: the upload of invoker files and the read of 1 invoker. An upload checks each file
 * in its order, and it keeps the invoker of each valid file with the OpenCelium user as its owner. Each invoker gets
 * its own invoker key. A file with errors, and a file above the limit of the setting {@value InvokerConfig#MAX_SIZE_MB},
 * is kept nowhere and does not stop the upload of the next file.
 * <p>
 * The invoker names of 1 owner are unique, not case-sensitive. A file with an invoker name that the owner uses already
 * gets the name with {@code _} and the lowest available number, and the warning. When the upload permits a replace, the
 * file replaces the invoker of the owner with that name instead, and the invoker keeps its invoker key. A file of the
 * same upload never replaces an invoker that an earlier file of the upload wrote. The database keeps the names unique
 * when uploads run at the same time: a file that meets a name or a replace of another upload tries again, up to
 * {@value #MAX_TRIES} tries. A read gives an invoker only to its owner, so the invoker of another owner and a key that
 * no invoker has give the same result.
 */
@Service
final class InvokerService {

	/** The number of random bytes of an invoker key: 128 bits. */
	private static final int KEY_BYTES = 16;

	private static final long FIRST_REVISION = 1;

	/** The tries for 1 file: each insert that meets a name of another upload and each replace that loses counts. */
	private static final int MAX_TRIES = 10;

	/** The first number for a name that the owner uses already. */
	private static final int FIRST_NUMBER = 2;

	/**
	 * The source of the invoker keys. The key gives no access and holds no secret, but the next key must not be
	 * guessable from the last one, so that an invoker key shows nothing about another upload.
	 */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private final InvokerCheckService checks;

	private final InvokerRepository invokers;

	InvokerService(InvokerCheckService checks, InvokerRepository invokers) {
		this.checks = checks;
		this.invokers = invokers;
	}

	/**
	 * The size limit is read once for the whole upload, so that 1 limit applies to each file of it. The files are read
	 * once, 1 at a time, and the service keeps none of them after its result: the files of a ZIP file are in memory
	 * 1 at a time.
	 *
	 * @param owner   the OpenCelium user who uploads; the owner of each new invoker
	 * @param files   the invoker files in the order of the upload
	 * @param replace {@code true} permits a file to replace the invoker of the owner with its name key
	 * @return 1 result for each file, in the same order
	 * @throws UploadRefusedException with {@link InvokerError#INVOKER_NAME_CONFLICT} when a file meets other uploads
	 *                                with its name in {@value #MAX_TRIES} tries; the invokers of the files before it
	 *                                stay
	 */
	List<UploadResult> upload(UserPrincipal owner, Iterable<InvokerFile> files, boolean replace) {
		long maxFileBytes = checks.maxFileBytes();
		Set<String> writtenNameKeys = new HashSet<>();
		List<UploadResult> results = new ArrayList<>();
		for (InvokerFile file : files) {
			results.add(upload(owner, file, maxFileBytes, replace, writtenNameKeys));
		}
		return results;
	}

	/**
	 * @param owner the OpenCelium user who reads
	 * @param key   the invoker key
	 * @return the invoker model; nothing when no invoker has the key or when the OpenCelium user is not its owner
	 */
	Optional<Invoker> read(UserPrincipal owner, String key) {
		return invokers.findOfOwner(key, owner.userId())
			.map(stored -> InvokerStorageMapping.toInvoker(stored.invoker()));
	}

	private UploadResult upload(UserPrincipal owner, InvokerFile file, long maxFileBytes, boolean replace,
			Set<String> writtenNameKeys) {
		if (file.content().length > maxFileBytes) {
			return new UploadResult.Invalid(file.name(), List.of(CheckError.ofFile(CheckErrorCode.INVOKER_TOO_LARGE)));
		}
		CheckResult checked = checks.check(file.content());
		if (!checked.valid()) {
			return new UploadResult.Invalid(file.name(), checked.errors());
		}
		return keep(owner, file.name(), checked.invoker(), replace, writtenNameKeys);
	}

	/**
	 * Keeps the invoker of a valid file. Each try reads the state of the owner again, so a try after another upload
	 * got its name first uses the state that this other upload left. A file replaces only when the upload permits it
	 * and no earlier file of the upload wrote the name key.
	 *
	 * @param writtenNameKeys the name keys that the files of this upload wrote already; a key is added when the file
	 *                        is kept
	 */
	private UploadResult keep(UserPrincipal owner, String fileName, Invoker model, boolean replace,
			Set<String> writtenNameKeys) {
		String nameKey = InvokerNames.nameKey(model.name());
		for (int attempt = 1; attempt <= MAX_TRIES; attempt++) {
			Optional<InvokerDocument> replaced = replace && !writtenNameKeys.contains(nameKey)
					? invokers.findOfOwnerByNameKey(owner.userId(), nameKey) : Optional.empty();
			Optional<UploadResult> kept = replaced.isPresent()
					? tryReplace(owner, fileName, model, nameKey, replaced.get(), writtenNameKeys)
					: tryInsert(owner, fileName, model, nameKey, writtenNameKeys);
			if (kept.isPresent()) {
				return kept.get();
			}
		}
		throw new UploadRefusedException(InvokerError.INVOKER_NAME_CONFLICT);
	}

	/**
	 * Replaces the invoker with the name and the parts of the file: the name is the same in the document and in its
	 * parts.
	 *
	 * @return the result; nothing when another replace of the invoker came first or the invoker is gone
	 */
	private Optional<UploadResult> tryReplace(UserPrincipal owner, String fileName, Invoker model, String nameKey,
			InvokerDocument stored, Set<String> writtenNameKeys) {
		InvokerDocument replacement = new InvokerDocument(stored.id(), owner.tenantId().value(), owner.userId(),
				model.name(), nameKey, stored.revision() + 1, stored.acl(), InvokerStorageMapping.toDocument(model));
		if (!invokers.replace(replacement)) {
			return Optional.empty();
		}
		writtenNameKeys.add(nameKey);
		return Optional.of(new UploadResult.Replaced(fileName, stored.id(), model.name()));
	}

	/**
	 * Inserts a new invoker with the name of the file, or with the lowest available number when the owner uses the
	 * name already. The name is the same in the document and in its parts, so that a read gives the stored name.
	 *
	 * @return the result; nothing when another upload kept the name between the lookup and the insert
	 */
	private Optional<UploadResult> tryInsert(UserPrincipal owner, String fileName, Invoker model, String nameKey,
			Set<String> writtenNameKeys) {
		boolean inUse = invokers.nameKeyInUse(owner.userId(), nameKey);
		String name = inUse ? lowestFreeNumberedName(owner, model.name()) : model.name();
		String storedNameKey = inUse ? InvokerNames.nameKey(name) : nameKey;
		String key = newKey();
		try {
			invokers.insert(new InvokerDocument(key, owner.tenantId().value(), owner.userId(), name, storedNameKey,
					FIRST_REVISION, List.of(), InvokerStorageMapping.toDocument(model, name)));
		}
		catch (DuplicateKeyException duplicate) {
			return Optional.empty();
		}
		writtenNameKeys.add(storedNameKey);
		return Optional.of(new UploadResult.Created(fileName, key, name,
				inUse ? List.of(UploadWarning.NAME_IN_USE) : List.of()));
	}

	private String lowestFreeNumberedName(UserPrincipal owner, String name) {
		int number = FIRST_NUMBER;
		String numbered = InvokerNames.numbered(name, number);
		while (invokers.nameKeyInUse(owner.userId(), InvokerNames.nameKey(numbered))) {
			number++;
			numbered = InvokerNames.numbered(name, number);
		}
		return numbered;
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
