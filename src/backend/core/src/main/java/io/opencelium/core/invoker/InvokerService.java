package io.opencelium.core.invoker;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.auth.UserPrincipal;

/**
 * The invokers of an OpenCelium user: the upload of invoker files and the read of 1 invoker. An upload checks each file
 * in its order, and it keeps the invoker of each valid file with the OpenCelium user as its owner. Each invoker gets
 * its own invoker key. A file with errors, and a file above the limit of the setting {@value InvokerConfig#MAX_SIZE_MB},
 * is kept nowhere and does not stop the upload of the next file. A read gives an invoker only to its owner, so the
 * invoker of another owner and a key that no invoker has give the same result.
 */
@Service
final class InvokerService {

	/** The number of random bytes of an invoker key: 128 bits. */
	private static final int KEY_BYTES = 16;

	private static final long FIRST_REVISION = 1;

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
	 * @param owner the OpenCelium user who uploads; the owner of each new invoker
	 * @param files the invoker files in the order of the upload
	 * @return 1 result for each file, in the same order
	 */
	List<UploadResult> upload(UserPrincipal owner, Iterable<InvokerFile> files) {
		long maxFileBytes = checks.maxFileBytes();
		List<UploadResult> results = new ArrayList<>();
		for (InvokerFile file : files) {
			results.add(upload(owner, file, maxFileBytes));
		}
		return results;
	}

	/**
	 * @param owner   the OpenCelium user who uploads; the owner of each new invoker
	 * @param files   the invoker files in the order of the upload
	 * @param replace {@code true} permits a file to replace the invoker of the owner with its name key
	 * @return 1 result for each file, in the same order
	 */
	List<UploadResult> upload(UserPrincipal owner, Iterable<InvokerFile> files, boolean replace) {
		throw new UnsupportedOperationException("not implemented");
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

	private UploadResult upload(UserPrincipal owner, InvokerFile file, long maxFileBytes) {
		if (file.content().length > maxFileBytes) {
			return new UploadResult.Invalid(file.name(), List.of(CheckError.ofFile(CheckErrorCode.INVOKER_TOO_LARGE)));
		}
		CheckResult checked = checks.check(file.content());
		if (!checked.valid()) {
			return new UploadResult.Invalid(file.name(), checked.errors());
		}
		Invoker model = checked.invoker();
		String key = newKey();
		invokers.insert(new InvokerDocument(key, owner.tenantId().value(), owner.userId(), model.name(),
				model.name().toLowerCase(Locale.ROOT), FIRST_REVISION, List.of(),
				InvokerStorageMapping.toDocument(model)));
		return new UploadResult.Created(file.name(), key, model.name());
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
