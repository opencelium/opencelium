package io.opencelium.core.invoker.store;

import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.acl.AclEntry;
import io.opencelium.common.acl.AclSubject;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.SubjectIconService;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.InvokerConfig;
import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.JsonObjectBody;
import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.shared.InvokerError;
import io.opencelium.core.invoker.shared.UploadRefusedException;
import io.opencelium.core.invoker.upload.InvokerFile;
import io.opencelium.core.invoker.use.InvokerUse;
import io.opencelium.core.user.UsernameLookup;

/**
 * The invokers of an OpenCelium user: the upload of invoker files, the make of 1 new invoker from its JSON form, the
 * list of the invokers that the user owns or that are shared with it, the list of each invoker of the tenant for the
 * tenant admin, the read of 1 invoker with its revision number and the fingerprint of its icon, the lookup of the
 * invokers of a download, and the delete of 1 invoker or of a list of invokers with their icons.
 * An upload checks each file in its order, and it keeps the invoker of each valid file with the OpenCelium user as its
 * owner. Each invoker gets its own invoker key. A file with errors, and a file above the limit of the setting
 * {@value InvokerConfig#MAX_SIZE_MB}, is kept nowhere and does not stop the upload of the next file.
 * <p>
 * The check converts an old invoker file, and each result of such a file tells so and holds the conversion warnings,
 * also when the result is {@link UploadResult.Invalid}. The warning about an invoker name in use comes after them in the
 * same list.
 * <p>
 * A make reads at most 1 byte more than the limit of the setting {@value InvokerConfig#MAX_SIZE_MB}, so a large body
 * never fills the memory. A body below the limit that is 1 JSON object gets the check of the JSON form of a change. A
 * valid invoker is kept with the OpenCelium user as the owner and no ACL entries, and with the invoker name as it is:
 * the unique index of the owner refuses a name that another invoker of the owner has, so a name in use needs no lookup
 * and gets no number.
 * <p>
 * The revision number of an invoker is 1 at the first upload and at a make, and each replace of its parts adds 1. A
 * change of the parts of an invoker is 1 conditional replace on the invoker key, the access condition of the access
 * control and the revision number that the caller read, so of 2 changes with the same revision number only 1 matches.
 * It gives the new invoker name as it is, never with a number, and it keeps the owner and the ACL entries.
 * <p>
 * The invoker names of 1 owner are unique, not case-sensitive. A file with an invoker name that the owner uses already
 * gets the name with {@code _} and the lowest available number, and the warning. When the upload permits a replace, the
 * file replaces the invoker of the owner with that name instead, and the invoker keeps its invoker key. An upload
 * replaces only an invoker of its sender, and the invoker keeps its ACL entries. A file of the same upload never
 * replaces an invoker that an earlier file of the upload wrote. The database keeps the names unique when uploads run at
 * the same time: a file that meets a name or a replace of another upload tries again, up to {@value #MAX_TRIES} tries.
 * A download finds each invoker before it gives a result, so that a key that no invoker has for the reader stops it
 * before the response has a byte, and it reads the model of an invoker only when its file is due. The service keeps no
 * copy of a deleted invoker.
 * <p>
 * The list, the read for the access level {@code view}, the download, the read for the access level {@code edit}, the
 * replace, the delete, the read of the owner and the ACL entries, and the set and the removal of 1 ACL entry reach the
 * invoker of another owner. The reads and the download by invoker keys find the invokers with the access condition of
 * the access control, so that the database returns an invoker only for an OpenCelium user with an access level on it.
 * The replace and the delete find them with the access condition for the access level {@code edit} or {@code delete},
 * so that the database changes an invoker only for an OpenCelium user who still has that access level in the write. The
 * read of 1 invoker then reads the owner and the ACL entries once and asks the access control for the access level that
 * the operation needs. An OpenCelium user without an access level gets the same result as for a key that no invoker
 * has, and an access level that is too low gets the refusal of the access control.
 * <p>
 * The list and the download of all invokers find the invokers with the list condition of the access control: the
 * invokers that the user owns and the invokers with an ACL entry for the user or for each OpenCelium user. The tenant
 * admin gets that list too, with the access level {@code admin} on each item, and an invoker of another owner without
 * an ACL entry is no item of it. The list of each invoker of the tenant reads the summaries of each invoker of the
 * current tenant. Both lists ask the access control for the access level of each item, and an invoker without an
 * access level for the reader is no item, so that a list never shows an invoker that a read refuses.
 * <p>
 * The list gives the fingerprint of the icon of each item, and the read for the access level {@code view} gives the
 * fingerprint of the icon of its invoker. The list reads the fingerprints of all its invokers with 1 read, and no read
 * gives a PNG. The icon is no part of the invoker: the replace of the parts and the upload with a replace keep it, and
 * the download holds none. The delete of 1 invoker or of a list deletes the invoker first, and then the icon of each
 * invoker that is gone. A list that the conditional delete did not delete in full, because another request changed
 * the access or removed an invoker in the meantime, deletes the icons of the keys that no invoker of the tenant has
 * any more, so an invoker that stays keeps its icon. A delete of an icon that fails after the delete of the invoker
 * leaves its exception to the caller, and no endpoint gives that icon, because the access rule of an icon examines
 * the invoker first.
 * <p>
 * A change examines the access level {@code edit} on its first read, before the caller compares the revision numbers,
 * so that a refusal of the access comes before a refusal of the revision number. A replace that matches nothing reads
 * the access rule again: an invoker that is gone, or that gives the OpenCelium user no access level any more, gives the
 * result of an unknown key, an access level below {@code edit} gives the refusal of the access control, and else
 * another write changed the invoker. A delete of 1 invoker or of a list reads the access rule of each key with 1 read
 * and asks the access control for the access level of each, before it deletes. A list with a key without an access
 * level gets the result with these keys only, also when other keys have an access level that is too low. Else a list
 * with a key whose access level is below {@code delete} gets the refusal of the access control, which names each such
 * key. In both cases the service deletes nothing. Else the service asks each {@link InvokerUse}, which the features
 * above the invokers implement, for the invoker keys of the list that a resource of the current tenant uses, of any
 * owner. When there are such keys, it deletes nothing and refuses with {@link InvokerInUseException}, which names each
 * such key and no resource. The refusals of the access come first, so that a sender without an access level on an
 * invoker, or with an access level below {@code delete}, learns nothing about the use of that invoker. Else 1
 * conditional delete removes the invokers of the list on which the OpenCelium user still has the access level
 * {@code delete}. The check of the use and the delete are 2 operations, and no lock joins them: a resource that a
 * request makes between them can name an invoker that is gone, and the read of that resource then shows no value and
 * no missing item. A delete of 1 invoker that matches nothing reads the access rule again, as a replace does, so an
 * access level that dropped below {@code delete} gives the refusal of the access control.
 * <p>
 * An invoker has 1 ACL entry or less for each OpenCelium user, and 1 entry or less for all OpenCelium users of the
 * tenant, which also gives its access level to an OpenCelium user that core adds later. The set and the
 * removal of an entry read the owner and the stored ACL entries 1 time in each round, ask the access control for the
 * access level {@code admin}, build the new list from the stored one, and write it in 1 conditional update that
 * matches only while the stored list is still the list of the read. The owner does not change, so an unchanged list
 * means an unchanged access level of the sender, and the write needs no copy of the access rule. The database changes
 * 1 invoker document atomically, so of 2 writes that read the same list only 1 matches, and no transaction is
 * necessary. A write that matches nothing lost a race: the next round reads the list and examines the access again,
 * up to {@value #MAX_ENTRY_TRIES} tries. A write of an ACL entry never changes the revision number.
 * <p>
 * The operations {@link #readForEdit}, {@link #revisionForEdit}, {@link #replace}, {@link #delete} and
 * {@link #deleteMany} are public, because the part {@code edit} uses them. The operations {@link #readAccess},
 * {@link #setUserEntry}, {@link #removeUserEntry}, {@link #setEveryoneEntry} and {@link #removeEveryoneEntry} are
 * public, because the part {@code access} uses them. The operations {@link #existsForView} and {@link #existsForEdit}
 * are public, because the part {@code icon} uses them. The operations {@link #readConfigForView} and
 * {@link #readConfigWithoutAccessLevel} are public, because the part {@code items} uses them. The second one examines
 * no access level on the invoker, because the read of a connector needs the items of its invoker for a reader who can
 * have none. The other operations are for the endpoints of this part.
 */
@Service
public final class InvokerService {

	/**
	 * The highest access level of the ACL entry for each OpenCelium user of the tenant. A higher access level stays
	 * with named OpenCelium users, so that an entry for each OpenCelium user never gives the access to the ACL entries.
	 */
	public static final AccessLevel HIGHEST_EVERYONE_LEVEL = AccessLevel.DELETE;

	/** The number of random bytes of an invoker key: 128 bits. */
	private static final int KEY_BYTES = 16;

	private static final long FIRST_REVISION = 1;

	/** The tries for 1 file: each insert that meets a name of another upload and each replace that loses counts. */
	private static final int MAX_TRIES = 10;

	/**
	 * The tries of the set or the removal of 1 ACL entry: each round in which another write of the list came between the
	 * read and the update counts. A round loses only to a write that changed the list, so the bound is far above the
	 * number of writers that meet in practice.
	 */
	private static final int MAX_ENTRY_TRIES = 10;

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
	 * Lists the invokers of the OpenCelium user: the invokers that it owns, and each invoker with an ACL entry for it
	 * or for each OpenCelium user. The tenant admin gets this list too and not each invoker of the tenant, see
	 * {@link #listAll}. The order is the order of the invoker names, not case-sensitive, and the order of the invoker
	 * keys for equal names. The list reads the summary of each invoker, not its model, and the usernames of the owners
	 * with 1 query, so that each username is the current one. Each item has the access level that the access control
	 * gives the OpenCelium user, and an invoker without an access level is no item, so that the list never shows an
	 * invoker that a read refuses. Each item has the fingerprint of the icon of its invoker, or none without an icon.
	 *
	 * @param reader the OpenCelium user who lists
	 * @return the invokers of the list; empty when the OpenCelium user has none
	 */
	List<InvokerListItem> list(UserPrincipal reader) {
		return itemsOf(reader, invokers.findListedSummariesOrderedByName(reader.userId()));
	}

	/**
	 * Lists each invoker of the current tenant, of each owner, also an invoker without an ACL entry for the OpenCelium
	 * user, for the tenant admin, in the order and with the items of {@link #list}. Each item has the access level that
	 * the access control gives the OpenCelium user who lists, which is {@code admin} for the tenant admin. The endpoint
	 * lets no other OpenCelium user call it, and the access control would give another user no item for an invoker
	 * without an access level.
	 *
	 * @param reader the tenant admin who lists
	 * @return the invokers of the current tenant; empty when the tenant has none
	 */
	List<InvokerListItem> listAll(UserPrincipal reader) {
		return itemsOf(reader, invokers.findSummariesOrderedByName());
	}

	/**
	 * The items of a list from the summaries: the usernames of the owners with 1 query, the fingerprints of the icons
	 * with 1 query, and the access level of the reader on each invoker from the access control. A summary without an
	 * access level for the reader gives no item.
	 */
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

	/**
	 * Reads 1 invoker for an OpenCelium user who needs the access level {@link AccessLevel#EDIT}, the stored form that
	 * a change of 1 operation or of some parts merges into: the owner, an OpenCelium user with an ACL entry that gives
	 * {@code edit} or more, and an OpenCelium user with such an ACL entry for each OpenCelium user. The read works as
	 * {@link #readForView} does, with the other access level.
	 *
	 * @param sender the OpenCelium user who changes the invoker
	 * @param key    the invoker key
	 * @return the invoker model with the revision number of the stored invoker; nothing when no invoker of the current
	 *         tenant has the key and when the sender has no access level on the invoker, so that the caller cannot tell
	 *         the 2 cases apart
	 * @throws ResourceAccessDeniedException when the access level of the sender on the invoker is below
	 *                                       {@link AccessLevel#EDIT}
	 */
	public Optional<InvokerWithRevision> readForEdit(UserPrincipal sender, String key) {
		return readWithAccess(sender, key, AccessLevel.EDIT);
	}

	/**
	 * Reads 1 invoker for an OpenCelium user who needs the access level {@link AccessLevel#VIEW}: the owner, an
	 * OpenCelium user with an ACL entry, and an OpenCelium user with an ACL entry for each OpenCelium user. The query
	 * of the read carries the access condition, so the database gives nothing for an invoker without an access level.
	 * The read then takes the owner and the ACL entries of the stored invoker once and asks the access control.
	 *
	 * @param reader the OpenCelium user who reads
	 * @param key    the invoker key
	 * @return the invoker model with the revision number of the stored invoker; nothing when no invoker of the current
	 *         tenant has the key and when the reader has no access level on the invoker, so that the caller cannot tell
	 *         the 2 cases apart
	 */
	Optional<InvokerWithRevision> readForView(UserPrincipal reader, String key) {
		return readWithAccess(reader, key, AccessLevel.VIEW);
	}

	/**
	 * Reads the config of 1 invoker for an OpenCelium user who needs the access level {@link AccessLevel#VIEW}, for a
	 * caller that has only the user ID of the sender. The read gives the owner, the ACL entries and the config, and no
	 * other part of the invoker, so that a large invoker does not make each read slow.
	 *
	 * @param userId the ID of the OpenCelium user who sends the request
	 * @param key    the invoker key
	 * @return the items of the config in the order of the invoker; nothing when no invoker of the current tenant has the
	 *         key and when the user has no access level on the invoker, so that the caller cannot tell the 2 cases
	 *         apart
	 */
	public Optional<List<ConfigItem>> readConfigForView(String userId, String key) {
		return invokers.findAccessConfigByKey(userId, key)
			.filter(stored -> access.require(userId, stored.rule(), AccessLevel.VIEW).isPresent())
			.map(InvokerAccessConfig::config);
	}

	/**
	 * Reads the config of 1 invoker of the current tenant without an access level on the invoker, for the read of a
	 * connector: its reader has an access level on the connector and can have none on the invoker, and the read must
	 * still mask each protected item and name each required item without a value. The read gives the config and no
	 * other part of the invoker, so that a large invoker does not make each read slow, and it reads no owner and no ACL
	 * entry. The caller must not give the result to a request that needs an access level on the invoker.
	 *
	 * @param key the invoker key
	 * @return the items of the config in the order of the invoker; empty when no invoker of the current tenant has the
	 *         key
	 */
	public List<ConfigItem> readConfigWithoutAccessLevel(String key) {
		return invokers.findConfigByKey(key);
	}

	/**
	 * Tells whether the invoker exists for an OpenCelium user who needs the access level {@link AccessLevel#VIEW}, for
	 * a caller that has only the user ID of the sender. The read gives the owner and the ACL entries and no part of the
	 * invoker.
	 *
	 * @param userId the ID of the OpenCelium user who sends the request
	 * @param key    the invoker key
	 * @return {@code true} when the user has an access level on the invoker; {@code false} when no invoker of the
	 *         current tenant has the key and when the user has no access level on the invoker, so that the caller
	 *         cannot tell the 2 cases apart
	 */
	public boolean existsForView(String userId, String key) {
		return findWithLevel(userId, key, AccessLevel.VIEW).isPresent();
	}

	/**
	 * Tells whether the invoker exists for an OpenCelium user who needs the access level {@link AccessLevel#EDIT}, for
	 * a caller that has only the user ID of the sender. The read gives the owner and the ACL entries and no part of the
	 * invoker.
	 *
	 * @param userId the ID of the OpenCelium user who sends the request
	 * @param key    the invoker key
	 * @return {@code true} when the access level of the user on the invoker contains {@link AccessLevel#EDIT};
	 *         {@code false} when no invoker of the current tenant has the key and when the user has no access level on
	 *         the invoker, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException when the access level of the user on the invoker is below
	 *                                       {@link AccessLevel#EDIT}
	 */
	public boolean existsForEdit(String userId, String key) {
		return findWithLevel(userId, key, AccessLevel.EDIT).isPresent();
	}

	/**
	 * Reads 1 invoker as {@link #readForView} does, with the fingerprint of its icon. The read of the icon follows the
	 * read of the invoker and gives no PNG, so an invoker that the reader cannot see shows nothing about its icon.
	 *
	 * @param reader the OpenCelium user who reads
	 * @param key    the invoker key
	 * @return the invoker model with the revision number of the stored invoker and the fingerprint of its icon, which
	 *         is {@code null} without an icon; nothing when no invoker of the current tenant has the key and when the
	 *         reader has no access level on the invoker, so that the caller cannot tell the 2 cases apart
	 */
	Optional<InvokerWithIcon> readWithIcon(UserPrincipal reader, String key) {
		return readForView(reader, key)
			.map(found -> new InvokerWithIcon(found.invoker(), found.revision(),
					icons.fingerprintOf(IconKind.INVOKERS, key).orElse(null)));
	}

	private Optional<InvokerWithRevision> readWithAccess(UserPrincipal reader, String key, AccessLevel needed) {
		return invokers.findWithAccessByKey(reader.userId(), key)
			.filter(stored -> access
				.require(reader.userId(), AclStorageMapping.toRule(stored.owner(), stored.acl()), needed)
				.isPresent())
			.map(InvokerService::withRevision);
	}

	private static InvokerWithRevision withRevision(InvokerDocument stored) {
		return new InvokerWithRevision(InvokerStorageMapping.toInvoker(stored.invoker()), stored.revision());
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
	 * Sets the access level of the ACL entry of 1 OpenCelium user, or adds the entry at the end of the list. An entry
	 * that has the access level already is no write.
	 *
	 * @param sender the OpenCelium user who changes the entry
	 * @param key    the invoker key
	 * @param userId the ID of the OpenCelium user of the entry; the caller makes sure that it is not the owner
	 * @param level  the new access level of the entry
	 * @return {@link AclChangeResult.Changed} with the owner and the ACL entries as the write stored them;
	 *         {@link AclChangeResult.Unchanged} when the entry has the access level already;
	 *         {@link AclChangeResult.NotFound} when no invoker of the current tenant has the key, or the sender has no
	 *         access level on it
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@link AccessLevel#ADMIN}
	 * @throws IllegalStateException         when {@value #MAX_ENTRY_TRIES} tries each met another write of the list
	 */
	public AclChangeResult setUserEntry(UserPrincipal sender, String key, String userId, AccessLevel level) {
		AclSubject subject = new AclSubject.User(userId);
		return changeEntry(sender, key, rule -> hasEntry(rule, subject, level),
				stored -> AclStorageMapping.withUserEntry(stored, userId, level));
	}

	/**
	 * Removes the ACL entry of 1 OpenCelium user. The removal of an entry that does not exist is no write.
	 *
	 * @param sender the OpenCelium user who removes the entry
	 * @param key    the invoker key
	 * @param userId the ID of the OpenCelium user of the entry; the caller makes sure that it is not the owner
	 * @return {@link AclChangeResult.Changed} with the owner and the ACL entries as the write stored them;
	 *         {@link AclChangeResult.Unchanged} when the user had no entry; {@link AclChangeResult.NotFound} when no
	 *         invoker of the current tenant has the key, or the sender has no access level on it
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@link AccessLevel#ADMIN}
	 * @throws IllegalStateException         when {@value #MAX_ENTRY_TRIES} tries each met another write of the list
	 */
	public AclChangeResult removeUserEntry(UserPrincipal sender, String key, String userId) {
		AclSubject subject = new AclSubject.User(userId);
		return changeEntry(sender, key, rule -> !hasEntryOf(rule, subject),
				stored -> AclStorageMapping.withoutUserEntry(stored, userId));
	}

	/**
	 * Sets the access level of the ACL entry for each OpenCelium user of the tenant, or adds the entry at the end of the
	 * list. The entry gives its access level also to an OpenCelium user that core adds later. An entry that has the
	 * access level already is no write.
	 *
	 * @param sender the OpenCelium user who changes the entry
	 * @param key    the invoker key
	 * @param level  the new access level of the entry; at most {@link #HIGHEST_EVERYONE_LEVEL}
	 * @return {@link AclChangeResult.Changed} with the owner and the ACL entries as the write stored them;
	 *         {@link AclChangeResult.Unchanged} when the entry has the access level already;
	 *         {@link AclChangeResult.NotFound} when no invoker of the current tenant has the key, or the sender has no
	 *         access level on it
	 * @throws IllegalArgumentException      when the access level is above {@link #HIGHEST_EVERYONE_LEVEL}; the service
	 *                                       reads and writes nothing then
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@link AccessLevel#ADMIN}
	 * @throws IllegalStateException         when {@value #MAX_ENTRY_TRIES} tries each met another write of the list
	 */
	public AclChangeResult setEveryoneEntry(UserPrincipal sender, String key, AccessLevel level) {
		if (!HIGHEST_EVERYONE_LEVEL.contains(level)) {
			throw new IllegalArgumentException("The access level for each OpenCelium user is "
					+ HIGHEST_EVERYONE_LEVEL.name().toLowerCase(Locale.ROOT) + " or lower.");
		}
		AclSubject subject = new AclSubject.Everyone();
		return changeEntry(sender, key, rule -> hasEntry(rule, subject, level),
				stored -> AclStorageMapping.withEveryoneEntry(stored, level));
	}

	/**
	 * Removes the ACL entry for each OpenCelium user of the tenant. The removal of an entry that does not exist is no
	 * write, and the entries of single OpenCelium users stay.
	 *
	 * @param sender the OpenCelium user who removes the entry
	 * @param key    the invoker key
	 * @return {@link AclChangeResult.Changed} with the owner and the ACL entries as the write stored them;
	 *         {@link AclChangeResult.Unchanged} when the invoker had no entry for each OpenCelium user;
	 *         {@link AclChangeResult.NotFound} when no invoker of the current tenant has the key, or the sender has no
	 *         access level on it
	 * @throws ResourceAccessDeniedException when the access level of the sender is below {@link AccessLevel#ADMIN}
	 * @throws IllegalStateException         when {@value #MAX_ENTRY_TRIES} tries each met another write of the list
	 */
	public AclChangeResult removeEveryoneEntry(UserPrincipal sender, String key) {
		AclSubject subject = new AclSubject.Everyone();
		return changeEntry(sender, key, rule -> !hasEntryOf(rule, subject), AclStorageMapping::withoutEveryoneEntry);
	}

	/**
	 * The rounds of a change of the ACL entries. Each round reads the owner and the stored entries, examines the access
	 * level {@link AccessLevel#ADMIN} of the sender, and then replaces the stored list with the changed list, only while
	 * the stored list is still the list of the read.
	 *
	 * @param done   tells whether the entries are as the request wants them, so that the round writes nothing
	 * @param change builds the new stored list from the stored list of the read
	 */
	private AclChangeResult changeEntry(UserPrincipal sender, String key, Predicate<AccessRule> done,
			UnaryOperator<List<Document>> change) {
		for (int attempt = 1; attempt <= MAX_ENTRY_TRIES; attempt++) {
			Optional<StoredAccess> stored = invokers.findStoredAccessByKey(key);
			if (stored.isEmpty() || access.require(sender.userId(), stored.get().rule(), AccessLevel.ADMIN).isEmpty()) {
				return new AclChangeResult.NotFound();
			}
			AccessRule rule = stored.get().rule();
			if (done.test(rule)) {
				return new AclChangeResult.Unchanged(rule);
			}
			List<Document> changed = change.apply(stored.get().entries());
			if (invokers.replaceAcl(key, stored.get().entries(), changed)) {
				return new AclChangeResult.Changed(AclStorageMapping.toRule(rule.owner(), changed));
			}
		}
		throw new IllegalStateException(
				"The ACL entries of an invoker changed in each of " + MAX_ENTRY_TRIES + " tries.");
	}

	private static boolean hasEntry(AccessRule rule, AclSubject subject, AccessLevel level) {
		return rule.entries().contains(new AclEntry(subject, level));
	}

	private static boolean hasEntryOf(AccessRule rule, AclSubject subject) {
		return rule.entries().stream().anyMatch(entry -> subject.equals(entry.subject()));
	}

	/**
	 * Reads the revision number of the invoker for an OpenCelium user who needs the access level
	 * {@link AccessLevel#EDIT}. The read gives the owner, the ACL entries and the revision number and no part of the
	 * invoker.
	 *
	 * @param sender the OpenCelium user who changes the invoker
	 * @param key    the invoker key
	 * @return the revision number of the stored invoker; nothing when no invoker of the current tenant has the key and
	 *         when the sender has no access level on the invoker, so that the caller cannot tell the 2 cases apart
	 * @throws ResourceAccessDeniedException when the access level of the sender on the invoker is below
	 *                                       {@link AccessLevel#EDIT}
	 */
	public OptionalLong revisionForEdit(UserPrincipal sender, String key) {
		return findWithLevel(sender.userId(), key, AccessLevel.EDIT).stream()
			.mapToLong(InvokerAccessRevision::revision)
			.findFirst();
	}

	/**
	 * Replaces the parts of the invoker, with its invoker name and its name key, in 1 conditional update: only when the
	 * access condition of the access control matches for the sender and its revision number is the given one. The
	 * invoker keeps its invoker key, its owner and its ACL entries. The name key changes with the name, and the unique
	 * index of the owner refuses a name key of another invoker of the owner, so a name in use needs no lookup before
	 * the write. When no invoker matches, a new read of the access rule tells whether the invoker is gone, the sender
	 * has no access level on it any more, its access level is below {@link AccessLevel#EDIT}, or another write changed
	 * it.
	 *
	 * @param sender   the OpenCelium user who changes the invoker
	 * @param key      the invoker key
	 * @param revision the revision number that the caller read
	 * @param model    the invoker model of a valid change
	 * @return what the replace did; nothing is replaced for any result but {@link ReplaceResult.Replaced}
	 * @throws ResourceAccessDeniedException when the replace matched nothing and the access level of the sender on the
	 *                                       invoker is below {@link AccessLevel#EDIT}
	 */
	public ReplaceResult replace(UserPrincipal sender, String key, long revision, Invoker model) {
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

	/**
	 * Makes a new invoker of the sender from the JSON form in the body, with a new invoker key, the first revision
	 * number and no ACL entries. The endpoint gives only a body with the media type JSON. The fields {@code key},
	 * {@code owner} and {@code icon} and the sample body of each request and response are not read.
	 *
	 * @param owner the OpenCelium user who makes the invoker; its owner
	 * @param body  the body of the request, the JSON form of the invoker
	 * @return what the make did; core keeps nothing for {@link MakeResult.Invalid} and {@link MakeResult.Refused}
	 * @throws IOException when the stream of the body cannot be read
	 */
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

	/**
	 * The access rule and the revision number of the invoker for an OpenCelium user who needs an access level; nothing
	 * when the user has no access level on the invoker.
	 *
	 * @throws ResourceAccessDeniedException when the access level of the user on the invoker is below the needed one
	 */
	private Optional<InvokerAccessRevision> findWithLevel(String userId, String key, AccessLevel needed) {
		return invokers.findAccessRevisionByKey(userId, key)
			.filter(stored -> access.require(userId, stored.rule(), needed).isPresent());
	}

	/**
	 * Deletes the invoker with the key in 1 conditional delete, only when the sender has the access level
	 * {@link AccessLevel#DELETE} on it and no resource of the current tenant uses the invoker. The service reads the
	 * owner and the ACL entries first and asks the access control, as the change does, then asks each
	 * {@link InvokerUse} whether a resource uses the invoker, and the delete carries the access condition with the
	 * access level {@code delete}. When the delete matches nothing, a new examination tells whether the invoker is gone
	 * or the sender has no access level on it any more, or its access level dropped below {@code delete}. After the
	 * invoker, it deletes the icon of the invoker.
	 *
	 * @param sender the OpenCelium user who deletes
	 * @param key    the invoker key
	 * @return {@code true} when the service deleted the invoker; {@code false} when no invoker of the current tenant
	 *         has the key, when the sender has no access level on it, and when another delete removed it first
	 * @throws ResourceAccessDeniedException without a key when the access level of the sender on the invoker is below
	 *                                       {@link AccessLevel#DELETE}, also when it dropped below it after the first
	 *                                       examination; the service deletes nothing
	 * @throws InvokerInUseException         with the invoker key when a resource of the current tenant uses the invoker,
	 *                                       also a resource of another owner; the service deletes nothing
	 */
	public boolean delete(UserPrincipal sender, String key) {
		if (findWithLevel(sender.userId(), key, AccessLevel.DELETE).isEmpty()) {
			return false;
		}
		refuseWhenInUse(List.of(key));
		if (invokers.deleteWithAccessByKeys(sender.userId(), List.of(key)) == 0) {
			// Throws when the access level of the sender dropped below delete after the first examination.
			findWithLevel(sender.userId(), key, AccessLevel.DELETE);
			return false;
		}
		icons.delete(IconKind.INVOKERS, key);
		return true;
	}

	/**
	 * Deletes the invokers with the keys. A key that the list names 2 times counts 1 time. The service reads the access
	 * rule of each key with 1 read and asks the access control for the access level {@link AccessLevel#DELETE} of the
	 * sender before it deletes anything: when 1 key has no invoker with an access level for the sender, it deletes
	 * nothing and names each such key; else, when the sender has an access level below {@code delete} on 1 invoker, it
	 * deletes nothing and refuses with each such key; else, when a resource of the current tenant uses an invoker of the
	 * list, it deletes nothing and refuses with each invoker key in use, also when the list has an invoker that no
	 * resource uses. Else it deletes with the access condition, without a transaction. When another delete removes an
	 * invoker of the list between the examination and the delete, the invoker is gone as the sender asked, and the
	 * result is the same.
	 * <p>
	 * Then it deletes the icons. When the conditional delete deleted as many invokers as the list has keys, it deletes
	 * the icon of each key. When it deleted fewer, an invoker of the list can stay, because the access level of the
	 * sender dropped below {@code delete} or ended between the examination and the delete, so the service reads which
	 * keys an invoker of the tenant still has, of any owner, and deletes only the icons of the other keys. An invoker
	 * that stays keeps its icon.
	 *
	 * @param sender the OpenCelium user who deletes
	 * @param keys   the invoker keys
	 * @return the keys that no invoker has or that the sender has no access level on, each 1 time, in the order of the
	 *         list; empty when the service deleted each invoker
	 * @throws ResourceAccessDeniedException with the keys of the invokers whose access level for the sender is below
	 *                                       {@link AccessLevel#DELETE}, each 1 time, in the order of the list; the
	 *                                       service deletes nothing
	 * @throws InvokerInUseException         with the keys of the invokers that a resource of the current tenant uses,
	 *                                       each 1 time, in the order of the list; the service deletes nothing
	 */
	public List<String> deleteMany(UserPrincipal sender, Collection<String> keys) {
		List<String> distinct = List.copyOf(new LinkedHashSet<>(keys));
		DeleteExamination examined = examineDelete(sender, distinct);
		if (!examined.withoutAccess().isEmpty()) {
			return examined.withoutAccess();
		}
		if (!examined.tooLow().isEmpty()) {
			throw new ResourceAccessDeniedException(examined.tooLow());
		}
		refuseWhenInUse(distinct);
		long deleted = invokers.deleteWithAccessByKeys(sender.userId(), distinct);
		icons.deleteAll(IconKind.INVOKERS, deleted == distinct.size() ? distinct : keysOfGoneInvokers(distinct));
		return List.of();
	}

	/**
	 * Asks each {@link InvokerUse} for the invoker keys of the list that a resource uses, and refuses when there are
	 * some. The refusal names the keys in the order of the list, whatever the order of the answers is.
	 *
	 * @param keys the invoker keys of a delete, each 1 time, that the sender may delete
	 * @throws InvokerInUseException when a resource uses at least 1 invoker of the list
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

	/** The keys that no invoker of the current tenant has, of any owner: the invokers that the delete removed. */
	private List<String> keysOfGoneInvokers(List<String> keys) {
		Set<String> existing = invokers.findExistingKeys(keys);
		return keys.stream().filter(key -> !existing.contains(key)).toList();
	}

	/**
	 * Sorts the keys by what the access control says about the sender: no access level on the invoker, or an access
	 * level below {@link AccessLevel#DELETE}. A key that no invoker of the current tenant has counts as no access level.
	 *
	 * @param keys the invoker keys, each 1 time
	 */
	private DeleteExamination examineDelete(UserPrincipal sender, List<String> keys) {
		Map<String, AccessLevel> levels = new HashMap<>();
		for (InvokerAccessIdentity found : invokers.findAccessIdentitiesByKeys(sender.userId(), keys)) {
			access.levelOf(sender.userId(), found.rule()).ifPresent(level -> levels.put(found.identity().key(), level));
		}
		return new DeleteExamination(keys.stream().filter(key -> !levels.containsKey(key)).toList(),
				keys.stream()
					.filter(key -> levels.containsKey(key) && !levels.get(key).contains(AccessLevel.DELETE))
					.toList());
	}

	/**
	 * @param withoutAccess the keys that no invoker of the current tenant has, or that the sender has no access level
	 *                      on
	 * @param tooLow        the keys of the invokers that the sender has an access level on that is below
	 *                      {@link AccessLevel#DELETE}
	 */
	private record DeleteExamination(List<String> withoutAccess, List<String> tooLow) {

	}

	/**
	 * Finds the invokers of a download, before any byte of the response. The invoker keys and the invoker names come
	 * from 1 read of these 2 fields, so that the models, which can be large, are not in memory. 1 invoker, also 1
	 * invoker key that the request names 2 times, gives its file with its model. 2 or more invokers give their files as
	 * a sequence in the order of the invoker keys of the request, or in the order of the list of the invokers, for a
	 * request of all invokers: the invokers that the reader owns and the invokers with an ACL entry for it. The
	 * sequence reads the model of an invoker only when it reaches its file. Each file has the file name of
	 * {@link DownloadFileNames}.
	 * <p>
	 * An invoker key that no invoker has, and the key of an invoker without an access level for the reader, give no
	 * file at all, and the result names each such key 1 time. A read of a model that fails, here for 1 invoker or later
	 * in the sequence, gives the failure to the caller.
	 *
	 * @param reader  the OpenCelium user who downloads
	 * @param request the invoker keys, or all invokers of the list
	 * @return the files; the keys without an invoker for the reader when some key has none; no invoker when the request
	 *         is for all invokers and the list is empty
	 */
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
			return new InvokerDownload.Single(fileOf(reader, identity, DownloadFileNames.fileName(identity.name())));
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
				DownloadFile file = fileOf(reader, identities.get(position), fileNames.get(position));
				position++;
				return file;
			}

		});
	}

	/**
	 * @throws NoSuchElementException when the invoker is gone, or the reader has no access level on it, since the first
	 *                                read
	 */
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
