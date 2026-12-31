package io.opencelium.core.invoker.store;

import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.EnumSet;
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
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.config.DownloadFileNames;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.JsonObjectBody;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.shared.UploadRefusedException;
import io.opencelium.core.invoker.upload.InvokerFile;
import io.opencelium.core.invoker.use.InvokerUse;
import io.opencelium.core.share.SharedResource;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.user.UsernameLookup;

/**
 * A read or a delete that finds nothing does not tell an unknown key from a missing access level: an endpoint must give
 * the same answer for both.
 */
@Service
public final class InvokerService implements SharedResource {

	private static final Set<AccessLevel> SHARE_LEVELS = EnumSet.of(AccessLevel.VIEW, AccessLevel.EDIT,
			AccessLevel.DELETE, AccessLevel.ADMIN);

	private static final int KEY_BYTES = 16;

	private static final long FIRST_REVISION = 1;

	private static final int MAX_REPLACE_TRIES = 10;

	/** A key gives no access, but a next key that can be guessed would show something about another upload. */
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private final InvokerCheckService checks;

	private final InvokerRepository invokers;

	private final UsernameLookup users;

	private final ResourceAccess access;

	private final SubjectIconService icons;

	private final List<InvokerUse> uses;

	InvokerService(InvokerCheckService checks, InvokerRepository invokers, UsernameLookup users,
			ResourceAccess access, SubjectIconService icons, List<InvokerUse> uses) {
		this.checks = checks;
		this.invokers = invokers;
		this.users = users;
		this.access = access;
		this.icons = icons;
		this.uses = List.copyOf(uses);
	}

	List<UploadResult> upload(UserPrincipal owner, Iterable<InvokerFile> files, boolean replace) {
		if (replace) {
			// Before the first file, so that core keeps no part of an upload that it refuses.
			access.requireUnlockedSender(owner.userId());
		}
		long maxFileBytes = checks.maxFileBytes();
		Set<String> writtenNameKeys = new HashSet<>();
		List<UploadResult> results = new ArrayList<>();
		for (InvokerFile file : files) {
			results.add(upload(owner, file, maxFileBytes, replace, writtenNameKeys));
		}
		return results;
	}

	List<InvokerListItem> list(UserPrincipal reader) {
		return itemsOf(reader, invokers.findListedSummariesOrderedByName(reader.userId()));
	}

	List<InvokerListItem> listAll(UserPrincipal reader) {
		return itemsOf(reader, invokers.findSummariesOrderedByName());
	}

	private List<InvokerListItem> itemsOf(UserPrincipal reader, List<InvokerSummary> summaries) {
		if (summaries.isEmpty()) {
			return List.of();
		}
		Map<String, String> usernames = users
			.usernamesOf(summaries.stream().map(summary -> summary.rule().owner()).collect(Collectors.toSet()));
		Map<String, String> fingerprints = icons.fingerprintsOf(IconKind.INVOKERS,
				summaries.stream().map(InvokerSummary::key).toList());
		return summaries.stream()
			.flatMap(summary -> access.levelOf(reader.userId(), summary.rule())
				.map(level -> InvokerListItem.of(summary, usernames.get(summary.rule().owner()), level,
						fingerprints.get(summary.key())))
				.stream())
			.toList();
	}

	public Optional<InvokerWithRevision> readForEdit(UserPrincipal sender, String key) {
		return readWithAccess(sender, key, AccessLevel.EDIT);
	}

	public Optional<InvokerWithRevision> readForView(UserPrincipal reader, String key) {
		return readWithAccess(reader, key, AccessLevel.VIEW);
	}

	public Optional<List<ConfigItem>> readConfigForView(String userId, String key) {
		return invokers.findAccessConfigByKey(userId, key)
			.filter(stored -> access.require(userId, stored.rule(), AccessLevel.VIEW).isPresent())
			.map(InvokerAccessConfig::config);
	}

	/** The result must not tell an unknown key from an invoker without {@code view}. */
	public Map<String, String> namesForView(UserPrincipal reader, Collection<String> keys) {
		return invokers.findNamesWithAccess(reader.userId(), keys);
	}

	/**
	 * This method and the 4 others {@code WithoutAccessLevel} are only for callers that examine the access to a
	 * connector, a workflow or a global variable: their OpenCelium user can have no access level on the invoker.
	 */
	public List<ConfigItem> readConfigWithoutAccessLevel(String key) {
		return invokers.findConfigByKey(key);
	}

	/**
	 * The items have only the name, the access and the required flag. The action must not keep them: the items of all
	 * invokers together can be too large for the memory.
	 */
	public void forEachConfigWithoutAccessLevel(Collection<String> keys, BiConsumer<String, List<ConfigItem>> action) {
		invokers.forEachItemAccess(keys, action);
	}

	public Optional<InvokerTestSource> readTestSourceWithoutAccessLevel(String key) {
		return invokers.findTestSourceByKey(key);
	}

	public Optional<Invoker> readForRunWithoutAccessLevel(String key) {
		return invokers.findModelByKey(key);
	}

	public Map<String, Long> readRevisionsWithoutAccessLevel(Collection<String> keys) {
		return invokers.findRevisionsByKeys(keys);
	}

	public boolean existsForView(String userId, String key) {
		return findWithLevel(userId, key, AccessLevel.VIEW).isPresent();
	}

	/** For a change of what belongs to the invoker and is no part of it, as its icon. */
	public boolean existsForChange(String userId, String key) {
		return findForActiveSender(userId, key, AccessLevel.EDIT).isPresent();
	}

	Optional<InvokerWithIcon> readWithIcon(UserPrincipal reader, String key) {
		return readForView(reader, key)
			.map(found -> new InvokerWithIcon(found.invoker(), found.revision(),
					icons.fingerprintOf(IconKind.INVOKERS, key).orElse(null)));
	}

	private Optional<InvokerWithRevision> readWithAccess(UserPrincipal reader, String key, AccessLevel needed) {
		return invokers.findWithAccessByKey(reader.userId(), key)
			.filter(stored -> access
				.require(reader.userId(), StoredAclMapping.toRule(stored.owner(), stored.acl()), needed)
				.isPresent())
			.map(InvokerService::withRevision);
	}

	private static InvokerWithRevision withRevision(InvokerDocument stored) {
		return new InvokerWithRevision(InvokerStorageMapping.toInvoker(stored.invoker()), stored.revision());
	}

	@Override
	public Optional<StoredAcl> readAcl(UserPrincipal sender, String key) {
		return invokers.findStoredAccessByKey(key)
			.filter(stored -> access.require(sender.userId(), stored.rule(), AccessLevel.ADMIN).isPresent());
	}

	@Override
	public boolean replaceAcl(UserPrincipal sender, String key, List<Document> expected, List<Document> entries) {
		return invokers.replaceAcl(sender.userId(), key, expected, entries);
	}

	@Override
	public Set<AccessLevel> levels() {
		return EnumSet.copyOf(SHARE_LEVELS);
	}

	@Override
	public String noun() {
		return "invoker";
	}

	public OptionalLong revisionForEdit(UserPrincipal sender, String key) {
		return findForActiveSender(sender.userId(), key, AccessLevel.EDIT).stream()
			.mapToLong(InvokerAccessRevision::revision)
			.findFirst();
	}

	public ReplaceResult replace(UserPrincipal sender, String key, long revision, Invoker model) {
		// Again: the condition of the write examines the access level, but not a lock of the sender.
		if (revisionForEdit(sender, key).isEmpty()) {
			return new ReplaceResult.UnknownKey();
		}
		try {
			String nameKey = InvokerNames.nameKey(model.name());
			if (invokers.replaceWithAccess(sender.userId(), key, revision, model.name(), nameKey,
					InvokerStorageMapping.toDocument(model))) {
				return new ReplaceResult.Replaced(revision + 1);
			}
		}
		catch (DuplicateKeyException duplicate) {
			return new ReplaceResult.NameInUse();
		}
		return findWithLevel(sender.userId(), key, AccessLevel.EDIT).isPresent() ? new ReplaceResult.OtherRevision()
				: new ReplaceResult.UnknownKey();
	}

	MakeResult make(UserPrincipal owner, InputStream body) throws IOException {
		long limit = checks.maxFileBytes();
		byte[] bytes = body.readNBytes(Math.toIntExact(limit + 1));
		if (bytes.length > limit) {
			return new MakeResult.Refused(InvokerError.INVOKER_TOO_LARGE);
		}
		Optional<JsonObjectBody> jsonForm = JsonObjectBody.parse(bytes);
		if (jsonForm.isEmpty()) {
			return new MakeResult.Refused(InvokerError.INVALID_MAKE_BODY);
		}
		CheckResult checked = checks.check(InvokerJsonForm.read(jsonForm.get().fields()));
		if (!checked.valid()) {
			return new MakeResult.Invalid(checked.errors());
		}
		Invoker model = checked.invoker();
		String key = newKey();
		try {
			invokers.insert(new InvokerDocument(key, owner.tenantId().value(), owner.userId(), model.name(),
					InvokerNames.nameKey(model.name()), FIRST_REVISION, List.of(),
					InvokerStorageMapping.toDocument(model)));
		}
		catch (DuplicateKeyException duplicate) {
			return new MakeResult.Refused(InvokerError.INVOKER_NAME_IN_USE);
		}
		return new MakeResult.Made(key, model, FIRST_REVISION);
	}

	private Optional<InvokerAccessRevision> findForActiveSender(String userId, String key, AccessLevel needed) {
		Optional<InvokerAccessRevision> found = findWithLevel(userId, key, needed);
		found.ifPresent(stored -> access.requireActiveSender(userId, stored.rule()));
		return found;
	}

	private Optional<InvokerAccessRevision> findWithLevel(String userId, String key, AccessLevel needed) {
		return invokers.findAccessRevisionByKey(userId, key)
			.filter(stored -> access.require(userId, stored.rule(), needed).isPresent());
	}

	public boolean delete(UserPrincipal sender, String key) {
		if (findForActiveSender(sender.userId(), key, AccessLevel.DELETE).isEmpty()) {
			return false;
		}
		refuseWhenInUse(List.of(key));
		if (invokers.deleteWithAccessByKeys(sender.userId(), List.of(key)) == 0) {
			// Throws when the access level of the sender dropped below delete after the first examination.
			findWithLevel(sender.userId(), key, AccessLevel.DELETE);
			return false;
		}
		// After the invoker: when this delete fails, nobody can read the icon, because its access needs the invoker.
		icons.delete(IconKind.INVOKERS, key);
		return true;
	}

	public List<String> deleteMany(UserPrincipal sender, Collection<String> keys) {
		List<String> distinct = List.copyOf(new LinkedHashSet<>(keys));
		DeleteExamination examined = examineDelete(sender, distinct);
		if (!examined.withoutAccess().isEmpty()) {
			return examined.withoutAccess();
		}
		if (!examined.tooLow().isEmpty()) {
			throw new ResourceAccessDeniedException(examined.tooLow());
		}
		access.requireActiveSenderForOwners(sender.userId(), examined.owners());
		refuseWhenInUse(distinct);
		long deleted = invokers.deleteWithAccessByKeys(sender.userId(), distinct);
		// Fewer deleted invokers than keys: an access level dropped in between, or another delete was first. An invoker
		// that stays keeps its icon.
		icons.deleteAll(IconKind.INVOKERS, deleted == distinct.size() ? distinct : keysOfGoneInvokers(distinct));
		return List.of();
	}

	/**
	 * Only after the check of the access: a sender who must not delete an invoker learns nothing about its use. No lock
	 * joins this check and the delete, so a connector that is made in between can name an invoker that is gone.
	 */
	private void refuseWhenInUse(List<String> keys) {
		Set<String> inUse = new HashSet<>();
		for (InvokerUse use : uses) {
			inUse.addAll(use.keysInUse(keys));
		}
		List<String> named = keys.stream().filter(inUse::contains).toList();
		if (!named.isEmpty()) {
			throw new InvokerInUseException(named);
		}
	}

	private List<String> keysOfGoneInvokers(List<String> keys) {
		Set<String> existing = invokers.findExistingKeys(keys);
		return keys.stream().filter(key -> !existing.contains(key)).toList();
	}

	private DeleteExamination examineDelete(UserPrincipal sender, List<String> keys) {
		Map<String, AccessLevel> levels = new HashMap<>();
		Set<String> owners = new HashSet<>();
		for (InvokerAccessIdentity found : invokers.findAccessIdentitiesByKeys(sender.userId(), keys)) {
			access.levelOf(sender.userId(), found.rule()).ifPresent(level -> levels.put(found.identity().key(), level));
			owners.add(found.rule().owner());
		}
		return new DeleteExamination(keys.stream().filter(key -> !levels.containsKey(key)).toList(),
				keys.stream()
					.filter(key -> levels.containsKey(key) && !levels.get(key).contains(AccessLevel.DELETE))
					.toList(),
				owners);
	}

	private record DeleteExamination(List<String> withoutAccess, List<String> tooLow, Set<String> owners) {

	}

	InvokerDownload download(UserPrincipal reader, DownloadRequest request) {
		if (request.all()) {
			List<InvokerIdentity> identities = invokers.findListedIdentitiesOrderedByName(reader.userId());
			return identities.isEmpty() ? new InvokerDownload.NoInvokers() : filesOf(reader, identities);
		}
		List<String> keys = List.copyOf(new LinkedHashSet<>(request.keys()));
		Map<String, InvokerIdentity> found = new HashMap<>();
		invokers.findAccessIdentitiesByKeys(reader.userId(), keys)
			.stream()
			.filter(each -> access.require(reader.userId(), each.rule(), AccessLevel.VIEW).isPresent())
			.forEach(each -> found.put(each.identity().key(), each.identity()));
		List<String> unknown = keys.stream().filter(key -> !found.containsKey(key)).toList();
		return unknown.isEmpty() ? filesOf(reader, keys.stream().map(found::get).toList())
				: new InvokerDownload.NotFound(unknown);
	}

	private InvokerDownload filesOf(UserPrincipal reader, List<InvokerIdentity> identities) {
		if (identities.size() == 1) {
			InvokerIdentity identity = identities.get(0);
			String fileName = DownloadFileNames.fileName(identity.name(), DownloadFile.EXTENSION);
			return new InvokerDownload.Single(fileOf(reader, identity, fileName));
		}
		List<String> fileNames = ZipFileNames.fileNames(identities.stream().map(InvokerIdentity::name).toList());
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
				DownloadFile file = fileOf(reader, identities.get(position), fileNames.get(position));
				position++;
				return file;
			}

		});
	}

	private DownloadFile fileOf(UserPrincipal reader, InvokerIdentity identity, String fileName) {
		return new DownloadFile(fileName, readForView(reader, identity.key()).orElseThrow().invoker());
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
	 * A refused insert needs no limit: only the unique index on the names of the owner refuses it, so the next insert
	 * has another name. The file keeps the names in use: with a new lookup it would lose each number to a parallel
	 * upload.
	 */
	private UploadResult keep(UserPrincipal owner, String fileName, CheckResult checked, boolean replace,
			Set<String> writtenNameKeys) {
		String nameKey = InvokerNames.nameKey(checked.invoker().name());
		Set<String> usedNameKeys = new HashSet<>();
		int lostReplaces = 0;
		while (lostReplaces < MAX_REPLACE_TRIES) {
			Optional<InvokerDocument> replaced = replace && !writtenNameKeys.contains(nameKey)
					? invokers.findOfOwnerByNameKey(owner.userId(), nameKey) : Optional.empty();
			Optional<UploadResult> kept = replaced.isPresent()
					? tryReplace(owner, fileName, checked, nameKey, replaced.get(), writtenNameKeys)
					: tryInsert(owner, fileName, checked, nameKey, writtenNameKeys, usedNameKeys);
			if (kept.isPresent()) {
				return kept.get();
			}
			if (replaced.isPresent()) {
				lostReplaces++;
			}
		}
		throw new UploadRefusedException(InvokerError.INVOKER_NAME_CONFLICT);
	}

	private Optional<UploadResult> tryReplace(UserPrincipal owner, String fileName, CheckResult checked,
			String nameKey, InvokerDocument stored, Set<String> writtenNameKeys) {
		Invoker model = checked.invoker();
		InvokerDocument replacement = new InvokerDocument(stored.id(), owner.tenantId().value(), owner.userId(),
				model.name(), nameKey, stored.revision() + 1, stored.acl(), InvokerStorageMapping.toDocument(model));
		access.requireUnlockedSender(owner.userId());
		if (!invokers.replace(replacement)) {
			return Optional.empty();
		}
		writtenNameKeys.add(nameKey);
		return Optional.of(new UploadResult.Replaced(fileName, stored.id(), model.name(), checked.converted(),
				checked.warnings()));
	}

	private Optional<UploadResult> tryInsert(UserPrincipal owner, String fileName, CheckResult checked,
			String nameKey, Set<String> writtenNameKeys, Set<String> usedNameKeys) {
		Invoker model = checked.invoker();
		boolean inUse = nameKeyInUse(owner, nameKey, usedNameKeys);
		String name = inUse
				? InvokerNames.NUMBERED.lowestFree(model.name(),
						numberedKey -> nameKeyInUse(owner, numberedKey, usedNameKeys))
				: model.name();
		String storedNameKey = inUse ? InvokerNames.nameKey(name) : nameKey;
		String key = newKey();
		try {
			invokers.insert(new InvokerDocument(key, owner.tenantId().value(), owner.userId(), name, storedNameKey,
					FIRST_REVISION, List.of(), InvokerStorageMapping.toDocument(model, name)));
		}
		catch (DuplicateKeyException duplicate) {
			usedNameKeys.add(storedNameKey);
			return Optional.empty();
		}
		writtenNameKeys.add(storedNameKey);
		return Optional.of(new UploadResult.Created(fileName, key, name, checked.converted(),
				inUse ? withNameInUse(checked.warnings()) : checked.warnings()));
	}

	private boolean nameKeyInUse(UserPrincipal owner, String nameKey, Set<String> usedNameKeys) {
		if (usedNameKeys.contains(nameKey)) {
			return true;
		}
		boolean inUse = invokers.nameKeyInUse(owner.userId(), nameKey);
		if (inUse) {
			usedNameKeys.add(nameKey);
		}
		return inUse;
	}

	private static List<InvokerWarning> withNameInUse(List<InvokerWarning> conversionWarnings) {
		List<InvokerWarning> warnings = new ArrayList<>(conversionWarnings);
		warnings.add(new InvokerWarning(null, null, WarningCode.NAME_IN_USE));
		return warnings;
	}

	private static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

}
