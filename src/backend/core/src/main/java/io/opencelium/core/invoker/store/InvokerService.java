package io.opencelium.core.invoker.store;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.invoker.CheckError;
import io.opencelium.core.invoker.CheckErrorCode;
import io.opencelium.core.invoker.CheckResult;
import io.opencelium.core.invoker.InvokerConfig;
import io.opencelium.core.invoker.InvokerError;
import io.opencelium.core.invoker.InvokerWarning;
import io.opencelium.core.invoker.UploadRefusedException;
import io.opencelium.core.invoker.WarningCode;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.upload.InvokerFile;
import io.opencelium.core.user.UsernameLookup;

/**
 * The invokers of an OpenCelium user: the upload of invoker files, the list of the invokers, the read of 1 invoker with
 * its revision number, the lookup of the invokers of a download, and the delete of 1 invoker or of a list of invokers.
 * An upload checks each file in its order, and it keeps the invoker of each valid file with the OpenCelium user as its
 * owner. Each invoker gets its own invoker key. A file with errors, and a file above the limit of the setting
 * {@value InvokerConfig#MAX_SIZE_MB}, is kept nowhere and does not stop the upload of the next file.
 * <p>
 * The check converts an old invoker file, and each result of such a file tells so and holds the conversion warnings,
 * also when the result is {@link UploadResult.Invalid}. The warning about an invoker name in use comes after them in the
 * same list.
 * <p>
 * The revision number of an invoker is 1 at the first upload, and each replace of its parts adds 1. A change of the
 * parts of an invoker is 1 conditional replace on the invoker key, the owner and the revision number that the caller
 * read, so of 2 changes with the same revision number only 1 matches. It gives the new invoker name as it is, never with
 * a number.
 * <p>
 * The invoker names of 1 owner are unique, not case-sensitive. A file with an invoker name that the owner uses already
 * gets the name with {@code _} and the lowest available number, and the warning. When the upload permits a replace, the
 * file replaces the invoker of the owner with that name instead, and the invoker keeps its invoker key. A file of the
 * same upload never replaces an invoker that an earlier file of the upload wrote. The database keeps the names unique
 * when uploads run at the same time: a file that meets a name or a replace of another upload tries again, up to
 * {@value #MAX_TRIES} tries. A read gives an invoker only to its owner, so the invoker of another owner and a key that
 * no invoker has give the same result. A download finds each invoker before it gives a result, so that a key that no
 * invoker of the owner has stops it before the response has a byte, and it reads the model of an invoker only when its
 * file is due. A delete reaches the invokers of its owner only, so the invoker of another owner and a key that no
 * invoker has give the same result, and the service keeps no copy of a deleted invoker.
 * <p>
 * The read of the owner and the ACL entries is the only operation that reaches the invoker of another owner: it reads
 * them once and asks the access control for the access level that the operation needs. An OpenCelium user without an
 * access level gets the same result as for a key that no invoker has, and an access level that is too low gets the
 * refusal of the access control.
 * <p>
 * The operations {@link #read}, {@link #revisionOf}, {@link #replace}, {@link #delete} and {@link #deleteMany} are
 * public, because the part {@code edit} uses them, and {@link #readAccess} is public, because the part {@code access}
 * uses it. The other operations are for the endpoints of this part.
 */
@Service
public final class InvokerService {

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

	private final UsernameLookup users;

	private final ResourceAccess access;

	InvokerService(InvokerCheckService checks, InvokerRepository invokers, UsernameLookup users,
			ResourceAccess access) {
		this.checks = checks;
		this.invokers = invokers;
		this.users = users;
		this.access = access;
	}

	/**
	 * The size limit of the files is read once for the whole upload, so that 1 limit applies to the size of each file of
	 * it. The check of an old file reads the setting again for the size of its converted invoker. The files are read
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
	 * Lists the invokers of the owner in the order of their invoker names, not case-sensitive. The list reads the
	 * summary of each invoker, not its model, and the usernames of the owners with 1 query, so that each username is the
	 * current one. The invokers of other owners are not in the list.
	 *
	 * @param owner the OpenCelium user who lists; the owner of each invoker in the list
	 * @return the invokers of the owner; empty when the owner has none
	 */
	List<InvokerListItem> list(UserPrincipal owner) {
		List<InvokerSummary> summaries = invokers.findSummariesOfOwnerOrderedByName(owner.userId());
		if (summaries.isEmpty()) {
			return List.of();
		}
		Map<String, String> usernames = users
			.usernamesOf(summaries.stream().map(InvokerSummary::owner).collect(Collectors.toSet()));
		return summaries.stream()
			.map(summary -> InvokerListItem.ofOwner(summary, usernames.get(summary.owner())))
			.toList();
	}

	/**
	 * @param owner the OpenCelium user who reads
	 * @param key   the invoker key
	 * @return the invoker model with the revision number of the stored invoker; nothing when no invoker has the key or
	 *         when the OpenCelium user is not its owner
	 */
	public Optional<InvokerWithRevision> read(UserPrincipal owner, String key) {
		return invokers.findOfOwner(key, owner.userId())
			.map(stored -> new InvokerWithRevision(InvokerStorageMapping.toInvoker(stored.invoker()),
					stored.revision()));
	}

	/**
	 * Reads the owner and the ACL entries of the invoker, of any owner in the current tenant, for an OpenCelium user
	 * who needs the access level {@link AccessLevel#ADMIN}, as the access endpoints do.
	 *
	 * @param sender the OpenCelium user who asks
	 * @param key    the invoker key
	 * @return the owner and the ACL entries; nothing when no invoker of the current tenant has the key and when the
	 *         sender has no access level on the invoker, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException when the access level of the sender on the invoker is below
	 *                                       {@link AccessLevel#ADMIN}
	 */
	public Optional<AccessRule> readAccess(UserPrincipal sender, String key) {
		return invokers.findAccessRuleByKey(key)
			.filter(rule -> access.require(sender.userId(), rule, AccessLevel.ADMIN).isPresent());
	}

	/**
	 * @param owner the OpenCelium user who changes the invoker
	 * @param key   the invoker key
	 * @return the revision number of the stored invoker; nothing when no invoker has the key or when the OpenCelium user
	 *         is not its owner
	 */
	public OptionalLong revisionOf(UserPrincipal owner, String key) {
		return invokers.findRevisionOfOwner(key, owner.userId());
	}

	/**
	 * Replaces the parts of the invoker, with its invoker name and its name key, in 1 conditional update: only when the
	 * OpenCelium user is its owner and its revision number is the given one. The invoker keeps its invoker key, its
	 * owner and its ACL entries. The name key changes with the name, and the unique index of the owner refuses a name
	 * key of another invoker, so a name in use needs no lookup before the write. When no invoker matches, a count with
	 * the same access condition tells whether the invoker is gone or another write changed it.
	 *
	 * @param owner    the OpenCelium user who changes the invoker
	 * @param key      the invoker key
	 * @param revision the revision number that the caller read
	 * @param model    the invoker model of a valid change
	 * @return what the replace did; nothing is replaced for any result but {@link ReplaceResult.Replaced}
	 */
	public ReplaceResult replace(UserPrincipal owner, String key, long revision, Invoker model) {
		InvokerDocument replacement = new InvokerDocument(key, owner.tenantId().value(), owner.userId(), model.name(),
				InvokerNames.nameKey(model.name()), revision + 1, List.of(), InvokerStorageMapping.toDocument(model));
		try {
			if (invokers.replace(replacement)) {
				return new ReplaceResult.Replaced(revision + 1);
			}
		}
		catch (DuplicateKeyException duplicate) {
			return new ReplaceResult.NameInUse();
		}
		return invokers.countOfOwnerByKeys(List.of(key), owner.userId()) > 0 ? new ReplaceResult.OtherRevision()
				: new ReplaceResult.UnknownKey();
	}

	/**
	 * Deletes the invoker with the key in 1 conditional delete, only when the OpenCelium user is its owner.
	 *
	 * @param owner the OpenCelium user who deletes
	 * @param key   the invoker key
	 * @return {@code true} when the service deleted the invoker; {@code false} when no invoker has the key, when the
	 *         OpenCelium user is not its owner, and when another delete removed it first
	 */
	public boolean delete(UserPrincipal owner, String key) {
		return invokers.deleteOfOwnerByKeys(List.of(key), owner.userId()) > 0;
	}

	/**
	 * Deletes the invokers with the keys. A key that the list names 2 times counts 1 time. The service counts the
	 * invokers of the owner with all keys first: when 1 key has no invoker of the owner, it deletes nothing and names
	 * each such key. Else it deletes with the same condition as the count, without a transaction. When another delete
	 * removes an invoker of the list between the count and the delete, the invoker is gone as the owner asked, and the
	 * result is the same.
	 *
	 * @param owner the OpenCelium user who deletes
	 * @param keys  the invoker keys
	 * @return the keys that no invoker of the owner has, each 1 time, in the order of the list; empty when the
	 *         service deleted each invoker
	 */
	public List<String> deleteMany(UserPrincipal owner, Collection<String> keys) {
		List<String> distinct = List.copyOf(new LinkedHashSet<>(keys));
		if (invokers.countOfOwnerByKeys(distinct, owner.userId()) == distinct.size()) {
			invokers.deleteOfOwnerByKeys(distinct, owner.userId());
			return List.of();
		}
		Set<String> found = invokers.findIdentitiesOfOwnerByKeys(distinct, owner.userId())
			.stream()
			.map(InvokerIdentity::key)
			.collect(Collectors.toSet());
		return distinct.stream().filter(key -> !found.contains(key)).toList();
	}

	/**
	 * Finds the invokers of a download, before any byte of the response. The invoker keys and the invoker names come
	 * from 1 read of these 2 fields, so that the models, which can be large, are not in memory. 1 invoker, also 1
	 * invoker key that the request names 2 times, gives its file with its model. 2 or more invokers give their files as
	 * a sequence in the order of the invoker keys of the request, or in the order of the invoker names, not
	 * case-sensitive, for a request of all invokers: the sequence reads the model of an invoker only when it reaches
	 * its file. Each file has the file name of {@link DownloadFileNames}.
	 * <p>
	 * An invoker key that no invoker of the owner has gives no file at all, and the result names each such key 1 time.
	 * A read of a model that fails, here for 1 invoker or later in the sequence, gives the failure to the caller.
	 *
	 * @param owner   the OpenCelium user who downloads
	 * @param request the invoker keys, or all invokers of the owner
	 * @return the files; the unknown invoker keys when some key has no invoker of the owner; no invoker when the
	 *         request is for all invokers and the owner has none
	 */
	InvokerDownload download(UserPrincipal owner, DownloadRequest request) {
		if (request.all()) {
			List<InvokerIdentity> identities = invokers.findIdentitiesOfOwnerOrderedByName(owner.userId());
			return identities.isEmpty() ? new InvokerDownload.NoInvokers() : filesOf(owner, identities);
		}
		List<String> keys = List.copyOf(new LinkedHashSet<>(request.keys()));
		Map<String, InvokerIdentity> found = new HashMap<>();
		invokers.findIdentitiesOfOwnerByKeys(keys, owner.userId())
			.forEach(identity -> found.put(identity.key(), identity));
		List<String> unknown = keys.stream().filter(key -> !found.containsKey(key)).toList();
		return unknown.isEmpty() ? filesOf(owner, keys.stream().map(found::get).toList())
				: new InvokerDownload.NotFound(unknown);
	}

	private InvokerDownload filesOf(UserPrincipal owner, List<InvokerIdentity> identities) {
		if (identities.size() == 1) {
			InvokerIdentity identity = identities.get(0);
			return new InvokerDownload.Single(fileOf(owner, identity, DownloadFileNames.fileName(identity.name())));
		}
		List<String> fileNames = DownloadFileNames.fileNames(identities.stream().map(InvokerIdentity::name).toList());
		return new InvokerDownload.Many(() -> new Iterator<>() {

			private int position;

			@Override
			public boolean hasNext() {
				return position < identities.size();
			}

			@Override
			public DownloadFile next() {
				if (!hasNext()) {
					throw new NoSuchElementException();
				}
				DownloadFile file = fileOf(owner, identities.get(position), fileNames.get(position));
				position++;
				return file;
			}

		});
	}

	/** @throws NoSuchElementException when the invoker is gone since the first read */
	private DownloadFile fileOf(UserPrincipal owner, InvokerIdentity identity, String fileName) {
		return new DownloadFile(fileName, read(owner, identity.key()).orElseThrow().invoker());
	}

	private UploadResult upload(UserPrincipal owner, InvokerFile file, long maxFileBytes, boolean replace,
			Set<String> writtenNameKeys) {
		if (file.content().length > maxFileBytes) {
			return new UploadResult.Invalid(file.name(), false, List.of(),
					List.of(CheckError.ofFile(CheckErrorCode.INVOKER_TOO_LARGE)));
		}
		CheckResult checked = checks.check(file.content());
		if (!checked.valid()) {
			return new UploadResult.Invalid(file.name(), checked.converted(), checked.warnings(), checked.errors());
		}
		return keep(owner, file.name(), checked, replace, writtenNameKeys);
	}

	/**
	 * Keeps the invoker of a valid file. Each try reads the state of the owner again, so a try after another upload
	 * got its name first uses the state that this other upload left. A file replaces only when the upload permits it
	 * and no earlier file of the upload wrote the name key.
	 *
	 * @param writtenNameKeys the name keys that the files of this upload wrote already; a key is added when the file
	 *                        is kept
	 */
	private UploadResult keep(UserPrincipal owner, String fileName, CheckResult checked, boolean replace,
			Set<String> writtenNameKeys) {
		String nameKey = InvokerNames.nameKey(checked.invoker().name());
		for (int attempt = 1; attempt <= MAX_TRIES; attempt++) {
			Optional<InvokerDocument> replaced = replace && !writtenNameKeys.contains(nameKey)
					? invokers.findOfOwnerByNameKey(owner.userId(), nameKey) : Optional.empty();
			Optional<UploadResult> kept = replaced.isPresent()
					? tryReplace(owner, fileName, checked, nameKey, replaced.get(), writtenNameKeys)
					: tryInsert(owner, fileName, checked, nameKey, writtenNameKeys);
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
	private Optional<UploadResult> tryReplace(UserPrincipal owner, String fileName, CheckResult checked,
			String nameKey, InvokerDocument stored, Set<String> writtenNameKeys) {
		Invoker model = checked.invoker();
		InvokerDocument replacement = new InvokerDocument(stored.id(), owner.tenantId().value(), owner.userId(),
				model.name(), nameKey, stored.revision() + 1, stored.acl(), InvokerStorageMapping.toDocument(model));
		if (!invokers.replace(replacement)) {
			return Optional.empty();
		}
		writtenNameKeys.add(nameKey);
		return Optional.of(new UploadResult.Replaced(fileName, stored.id(), model.name(), checked.converted(),
				checked.warnings()));
	}

	/**
	 * Inserts a new invoker with the name of the file, or with the lowest available number when the owner uses the
	 * name already. The name is the same in the document and in its parts, so that a read gives the stored name.
	 *
	 * @return the result; nothing when another upload kept the name between the lookup and the insert
	 */
	private Optional<UploadResult> tryInsert(UserPrincipal owner, String fileName, CheckResult checked,
			String nameKey, Set<String> writtenNameKeys) {
		Invoker model = checked.invoker();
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
		return Optional.of(new UploadResult.Created(fileName, key, name, checked.converted(),
				inUse ? withNameInUse(checked.warnings()) : checked.warnings()));
	}

	/**
	 * The warning about the name comes after the conversion warnings, so the list keeps the order of the changes. It
	 * has no line number and no element path, because it is about the whole file. The list is not cut after the join:
	 * the converter limits the conversion warnings, and this warning comes on top of that limit.
	 */
	private static List<InvokerWarning> withNameInUse(List<InvokerWarning> conversionWarnings) {
		List<InvokerWarning> warnings = new ArrayList<>(conversionWarnings);
		warnings.add(new InvokerWarning(null, null, WarningCode.NAME_IN_USE));
		return warnings;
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
