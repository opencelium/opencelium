package io.opencelium.core.invoker.store;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.share.move.MovableResources;
import io.opencelium.core.share.move.NameRevision;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The invokers collection, limited to the invokers of the current tenant: each operation goes through the
 * tenant-document access, so an invoker of another tenant looks like an invoker that does not exist. A condition that
 * limits an operation to the invokers that a caller can reach is part of the method, and no caller can leave it out.
 * The upload reaches an invoker only for its owner. The read of 1 invoker and the download by invoker keys reach the
 * invokers that the access condition of the access control matches for the user ID that the caller gives: the database
 * returns nothing for an invoker without an access level, so that its model never leaves the database, as for a key
 * that no invoker has. The change and the delete reach only the invokers on which the user has the access level
 * {@code edit} or {@code delete}, so that the database examines the access level in the write itself and an ACL entry
 * that another write lowered after the examination of the service gives no write. The service then asks the
 * access control for the access level of each invoker that a read gives. The list and the download of all invokers
 * reach the invokers that the list condition of the access control matches: the invokers that the user owns and the
 * invokers with an ACL entry for the user, also for the tenant admin. Only the list of each invoker of the tenant has
 * no condition: it reaches each invoker of the current tenant, and the service asks the access control for the access
 * level of each item. The read and the write of the ACL entries also reach an invoker of any owner, because the
 * service examines the access level first, with the owner and the ACL entries that it reads. The read of the config
 * by invoker key has no condition either: it serves the read of a connector, whose reader has an access level on the
 * connector and can have none on its invoker, and it gives only the config. The read of the items by a list of invoker
 * keys has none for the check of a workflow, whose sender has an access level on each connector and can have none on its
 * invoker, and it gives only the name, the access and the required flag of each item, for 1 invoker at a time. The read
 * of the parts for a connector test has no condition for the same reason, and it gives only the config, the
 * authentication steps, the test operation and the revision number. The read of the model for a run has none, because the
 * owner of a workflow can have no access level on the invoker. The read of the revision numbers by invoker keys
 * has no condition either, because the read and the list of connectors compare them for a reader who can have no
 * access level on the invoker, and it gives only the invoker key and the revision number of each invoker. A read of
 * the invoker keys and the invoker names gives only these 2 fields, a read of the revision number gives only the
 * access rule and the revision number, and a read of the summaries gives only the fields of the list, so that the
 * parts of the invokers stay in the database. A list is in the order of the name keys, and the invoker key breaks a
 * tie, so that the list and the download of all invokers have 1 order. The write of the ACL entries replaces the
 * whole list, only when the stored list is still the list that the caller read, and it never changes the revision
 * number. A change of the parts keeps the owner and the ACL entries. The move of the invokers of a deleted OpenCelium
 * user to a new owner and the removal of the ACL entries for that OpenCelium user have no condition of the access
 * control either: only the delete of an OpenCelium user calls them, and its sender has the access level {@code admin}
 * on each invoker of the tenant. A move reaches an invoker only while the old owner still owns it, so that an invoker
 * never moves 2 times.
 */
@Repository
class InvokerRepository implements MovableResources {

	/** The order of the name keys, which is the order of the invoker names, not case-sensitive, and the invoker key. */
	private static final Sort BY_NAME = Sort.by(Sort.Order.asc(InvokerDocument.NAME_KEY),
			Sort.Order.asc(InvokerDocument.ID));

	/** The stored fields of a {@link NameRevision} without the invoker key, which each read gives. */
	private static final String[] NAME_REVISION_FIELDS = { InvokerDocument.NAME, InvokerDocument.NAME_KEY,
			InvokerDocument.REVISION };

	private final TenantDocuments documents;

	private final ResourceAccess access;

	InvokerRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	/**
	 * @throws IllegalArgumentException                      when the invoker is not of the current tenant
	 * @throws org.springframework.dao.DuplicateKeyException when the owner has an invoker with the name key already,
	 *                                                       also one that another upload kept a moment before
	 */
	void insert(InvokerDocument invoker) {
		documents.insert(invoker);
	}

	/**
	 * @param ownerId the ID of the OpenCelium user
	 * @param nameKey the name key of an invoker name
	 * @return {@code true} when an invoker of the owner has the name key
	 */
	@Override
	public boolean nameKeyInUse(String ownerId, String nameKey) {
		return documents.count(InvokerDocument.class,
				where(InvokerDocument.OWNER).is(ownerId).and(InvokerDocument.NAME_KEY).is(nameKey)) > 0;
	}

	/**
	 * @param ownerId the ID of the OpenCelium user
	 * @param nameKey the name key of an invoker name
	 * @return the invoker of the owner with the name key; nothing when the owner has none
	 */
	Optional<InvokerDocument> findOfOwnerByNameKey(String ownerId, String nameKey) {
		return documents.findOne(InvokerDocument.class,
				where(InvokerDocument.OWNER).is(ownerId).and(InvokerDocument.NAME_KEY).is(nameKey));
	}

	/**
	 * Replaces the invoker name, the name key, the revision and the parts of the invoker with the key of the
	 * replacement, in 1 conditional update: only when the owner of the replacement is its owner and its stored revision
	 * is 1 less than the revision of the replacement. The ACL entries stay.
	 *
	 * @param replacement the invoker with the key of the stored invoker and the next revision
	 * @return {@code true} when the invoker is replaced; {@code false} when no invoker matches the condition, for
	 *         example after another replace of the same invoker
	 * @throws org.springframework.dao.DuplicateKeyException when the invoker matches the condition and the name key of
	 *                                                       the replacement is the name key of another invoker of the
	 *                                                       owner; nothing is replaced
	 */
	boolean replace(InvokerDocument replacement) {
		return documents.update(InvokerDocument.class,
				where(InvokerDocument.ID).is(replacement.id())
					.and(InvokerDocument.OWNER).is(replacement.owner())
					.and(InvokerDocument.REVISION).is(replacement.revision() - 1),
				contentChange(replacement.name(), replacement.nameKey(), replacement.revision(),
						replacement.invoker())) > 0;
	}

	/**
	 * Replaces the invoker name, the name key, the revision and the parts of the invoker with the key, in 1 conditional
	 * update: only when the user has the access level {@link AccessLevel#EDIT} on the invoker and its stored revision
	 * is the revision that the caller read. A share does not change the revision, so the condition on the access level
	 * is what refuses an ACL entry that another write lowered after the examination. The owner and the ACL entries
	 * stay, so that the invoker names of its owner stay unique.
	 *
	 * @param userId   the ID of the OpenCelium user who changes the invoker
	 * @param key      the invoker key
	 * @param revision the revision number that the caller read; the invoker gets the next one
	 * @param name     the new invoker name
	 * @param nameKey  the name key of the new invoker name
	 * @param parts    the new parts of the invoker, in the stored form of the invoker model
	 * @return {@code true} when the invoker is replaced; {@code false} when no invoker has the key, when the access
	 *         level of the user on it is below {@code edit} or missing, and when its stored revision is not the
	 *         revision that the caller read
	 * @throws org.springframework.dao.DuplicateKeyException when the invoker matches the condition and the name key
	 *                                                       is the name key of another invoker of its owner; nothing
	 *                                                       is replaced
	 */
	boolean replaceWithAccess(String userId, String key, long revision, String name, String nameKey,
			Document parts) {
		return documents.update(InvokerDocument.class,
				new Criteria().andOperator(where(InvokerDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EDIT), where(InvokerDocument.REVISION).is(revision)),
				contentChange(name, nameKey, revision + 1, parts)) > 0;
	}

	private static Update contentChange(String name, String nameKey, long revision, Document parts) {
		return new Update().set(InvokerDocument.NAME, name)
			.set(InvokerDocument.NAME_KEY, nameKey)
			.set(InvokerDocument.REVISION, revision)
			.set(InvokerDocument.INVOKER, parts);
	}

	/**
	 * Reads the whole invoker, with its owner and its ACL entries, only when the access condition of the user matches:
	 * for an invoker without an access level the database returns nothing, as for a key that no invoker has, so the
	 * model of such an invoker never leaves the database. The caller still examines the access level of the user on
	 * the owner and the ACL entries that this read gives.
	 *
	 * @param userId the ID of the OpenCelium user who reads
	 * @param key    the invoker key
	 * @return the invoker with the key when the OpenCelium user has an access level on it; nothing for a key that no
	 *         invoker of the current tenant has and for an invoker without an access level for the user
	 */
	Optional<InvokerDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(InvokerDocument.class,
				new Criteria().andOperator(where(InvokerDocument.ID).is(key), access.accessCondition(userId)));
	}


	/**
	 * Reads only the invoker keys of the invokers with these invoker keys, of any owner in the current tenant and
	 * without the access condition, so that no part of an invoker is read. The caller uses it to find the invokers that
	 * a conditional delete did not remove.
	 *
	 * @param keys the invoker keys
	 * @return the keys among them that an invoker of the current tenant has; empty when no invoker has one
	 */
	Set<String> findExistingKeys(Collection<String> keys) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).in(keys), Sort.unsorted(),
					InvokerDocument.NAME)
			.stream()
			.map(found -> found.getString(InvokerDocument.ID))
			.collect(Collectors.toSet());
	}

	/**
	 * Reads only the owner and the ACL entries, so that the parts of the invoker stay in the database, and keeps the ACL
	 * entries as the database stores them, for {@link #replaceAcl}. The read has no condition on the owner, because the
	 * access rule of the invoker decides who has access: the caller examines it.
	 *
	 * @param key the invoker key
	 * @return the owner and the ACL entries as the model and as stored; nothing for a key that no invoker of the current
	 *         tenant has
	 */
	Optional<StoredAcl> findStoredAccessByKey(String key) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).is(key), Sort.unsorted(),
					StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	/**
	 * Replaces the list of ACL entries in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#ADMIN} on the invoker and the stored list is equal to the list that the caller read, in each
	 * entry, each field and the order. Thus the write keeps the access level that the caller examined: a write that
	 * changed the list in between, or an access level of the user that dropped, makes the update match nothing. It
	 * never changes the revision number.
	 *
	 * @param userId   the ID of the OpenCelium user who changes the list
	 * @param key      the invoker key
	 * @param expected the stored entries that the caller read; empty for an invoker with no entry, also an invoker that
	 *                 has no stored list
	 * @param entries  the new stored entries
	 * @return {@code true} when the list is replaced; {@code false} when no invoker has the key, the access level of the
	 *         user on it is below {@code admin} or missing, or the stored list is not the expected one
	 */
	boolean replaceAcl(String userId, String key, List<Document> expected, List<Document> entries) {
		Criteria unchanged = expected.isEmpty()
				? new Criteria().orOperator(where(InvokerDocument.ACL).is(List.of()),
						where(InvokerDocument.ACL).is(null))
				: where(InvokerDocument.ACL).is(expected);
		return documents.update(InvokerDocument.class,
				new Criteria().andOperator(where(InvokerDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.ADMIN), unchanged),
				new Update().set(InvokerDocument.ACL, entries)) > 0;
	}

	/**
	 * Reads only the owner, the ACL entries and the revision number, only when the access condition of the user
	 * matches, so that the parts of the invoker stay in the database. The caller still examines the access level of the
	 * user on the access rule that this read gives.
	 *
	 * @param userId the ID of the OpenCelium user who reads
	 * @param key    the invoker key
	 * @return the access rule and the revision number of the invoker with the key when the OpenCelium user has an
	 *         access level on it; nothing for a key that no invoker of the current tenant has and for an invoker
	 *         without an access level for the user
	 */
	Optional<InvokerAccessRevision> findAccessRevisionByKey(String userId, String key) {
		return documents
			.findFields(InvokerDocument.class,
					new Criteria().andOperator(where(InvokerDocument.ID).is(key), access.accessCondition(userId)),
					Sort.unsorted(), InvokerAccessRevision.fields())
			.stream()
			.findFirst()
			.map(InvokerAccessRevision::of);
	}

	/**
	 * Reads only the owner, the ACL entries and the config, only when the access condition of the user matches, so that
	 * the operations and the authentication steps of the invoker stay in the database. The caller still examines the
	 * access level of the user on the access rule that this read gives.
	 *
	 * @param userId the ID of the OpenCelium user who reads
	 * @param key    the invoker key
	 * @return the access rule and the config of the invoker with the key when the OpenCelium user has an access level
	 *         on it; nothing for a key that no invoker of the current tenant has and for an invoker without an access
	 *         level for the user
	 */
	Optional<InvokerAccessConfig> findAccessConfigByKey(String userId, String key) {
		return documents
			.findFields(InvokerDocument.class,
					new Criteria().andOperator(where(InvokerDocument.ID).is(key), access.accessCondition(userId)),
					Sort.unsorted(), InvokerAccessConfig.fields())
			.stream()
			.findFirst()
			.map(InvokerAccessConfig::of);
	}

	/**
	 * Reads only the config of the invoker with the key, without a condition of the access control, so that the
	 * operations and the authentication steps of the invoker stay in the database. The caller must be sure that its
	 * request needs no access level on the invoker.
	 *
	 * @param key the invoker key
	 * @return the items of the config in their stored order; empty for a key that no invoker of the current tenant has,
	 *         and for an invoker without a config
	 */
	List<ConfigItem> findConfigByKey(String key) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).is(key), Sort.unsorted(),
					InvokerStorageMapping.configField())
			.stream()
			.findFirst()
			.map(InvokerStorageMapping::toConfig)
			.orElse(List.of());
	}

	/**
	 * Reads only the invoker key and the name, the access and the required flag of each item of each invoker with one of
	 * these invoker keys, without a condition of the access control. The default values stay in the database. The action
	 * gets 1 invoker at a time, because nothing limits the number of the invokers, and the items of all of them together
	 * can be too large for the memory. The caller must be sure that its request needs no access level on the invokers.
	 *
	 * @param keys   the invoker keys; no key makes no query
	 * @param action gets the invoker key and the items of each invoker of the current tenant among the keys, in no order of
	 *               the invokers: the items with only these 3 fields and in their stored order, and no item for an invoker
	 *               without a config. It gets nothing for a key that no invoker has.
	 */
	void forEachItemAccess(Collection<String> keys, BiConsumer<String, List<ConfigItem>> action) {
		if (keys.isEmpty()) {
			return;
		}
		documents.forEachFields(InvokerDocument.class, where(InvokerDocument.ID).in(keys),
				found -> action.accept(found.getString(InvokerDocument.ID), InvokerStorageMapping.toConfig(found)),
				InvokerStorageMapping.itemAccessFields());
	}

	/**
	 * Reads only the parts of the invoker that a connector test needs, without a condition of the access control, so
	 * that the other fields of the invoker document stay in the database: the config, the authentication steps, the
	 * test operation and the revision number. The caller must be sure that its request needs no access level on the
	 * invoker, and must not give the other operations of the invoker to anybody.
	 *
	 * @param key the invoker key
	 * @return the parts for a connector test; nothing for a key that no invoker of the current tenant has
	 */
	Optional<InvokerTestSource> findTestSourceByKey(String key) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).is(key), Sort.unsorted(),
					InvokerTestSource.fields())
			.stream()
			.findFirst()
			.map(InvokerTestSource::of);
	}

	/**
	 * Reads the model of an invoker for a run, without a condition of the access control. The caller must be sure that its
	 * request needs no access level on the invoker.
	 *
	 * @param key the invoker key
	 * @return the model of the invoker; nothing for a key that no invoker of the current tenant has
	 */
	Optional<Invoker> findModelByKey(String key) {
		return documents.findOne(InvokerDocument.class, where(InvokerDocument.ID).is(key))
			.map(stored -> InvokerStorageMapping.toInvoker(stored.invoker()));
	}

	/**
	 * Reads only the invoker key and the revision number of each invoker with one of these invoker keys, without a
	 * condition of the access control, so that no other field of an invoker is read. The caller must be sure that its
	 * request needs no access level on the invoker, and that it gives no more than a comparison of the revision numbers
	 * to anybody.
	 *
	 * @param keys the invoker keys
	 * @return the revision number of each invoker of the current tenant among the keys, by invoker key; a key that no
	 *         invoker has is not in the map, and the map is empty for no key
	 */
	Map<String, Long> findRevisionsByKeys(Collection<String> keys) {
		if (keys.isEmpty()) {
			return Map.of();
		}
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).in(keys), Sort.unsorted(),
					InvokerDocument.REVISION)
			.stream()
			.collect(Collectors.toUnmodifiableMap(found -> found.getString(InvokerDocument.ID),
					found -> found.get(InvokerDocument.REVISION, Number.class).longValue()));
	}

	/**
	 * Reads only the invoker key and the invoker name of each invoker that the list condition of the user matches: the
	 * invokers that the user owns and the invokers with an ACL entry for the user or for each OpenCelium user, also for
	 * the tenant admin. The database orders them by name key, which is the order of the invoker names, not
	 * case-sensitive: without a collation it compares the name keys by their code points. The invoker key breaks a tie
	 * between 2 invokers with the same name key of different owners.
	 *
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the invoker key and the invoker name of each matching invoker, in the order of the name keys; empty when
	 *         no invoker matches
	 */
	List<InvokerIdentity> findListedIdentitiesOrderedByName(String userId) {
		return documents
			.findFields(InvokerDocument.class, access.listCondition(userId), BY_NAME, withSortKey(InvokerDocument.NAME))
			.stream()
			.map(InvokerIdentity::of)
			.toList();
	}

	/**
	 * Reads only the fields of the summary of each invoker that the list condition of the user matches, with the owner
	 * and the ACL entries. The order is the same as in {@link #findListedIdentitiesOrderedByName}.
	 *
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the summary of each matching invoker, in the order of the name keys; empty when no invoker matches
	 */
	List<InvokerSummary> findListedSummariesOrderedByName(String userId) {
		return summariesMatching(access.listCondition(userId));
	}

	/**
	 * Reads the summary of each invoker of the current tenant, of each owner, as
	 * {@link #findListedSummariesOrderedByName} does, without a condition of the access control. The caller asks the
	 * access control for the access level of each summary.
	 *
	 * @return the summary of each invoker of the current tenant, in the order of the name keys; empty when the tenant has
	 *         none
	 */
	List<InvokerSummary> findSummariesOrderedByName() {
		return summariesMatching(new Criteria());
	}

	/**
	 * Reads only the fields of the summary. The database shortens the description and the tags and counts the
	 * operations: nothing limits these parts of 1 invoker except its full size, and the parts of many invokers together
	 * would fill the memory of core for each tenant.
	 */
	private List<InvokerSummary> summariesMatching(Criteria condition) {
		return documents
			.findCalculatedFields(InvokerDocument.class, condition, BY_NAME,
					InvokerStorageMapping.calculatedSummaryFields(), withSortKey(InvokerStorageMapping.summaryFields()))
			.stream()
			.map(InvokerStorageMapping::toSummary)
			.toList();
	}

	/**
	 * The fields of a read of a list and the name key, which is the first sort key. With the sort key in the
	 * projection, the database projects the documents before it sorts them, so the sort holds the small fields and
	 * never the parts of the invokers. Without it the sort holds the whole documents, and a large invoker fills the
	 * memory of the sort.
	 */
	private static String[] withSortKey(String... fields) {
		String[] withKey = Arrays.copyOf(fields, fields.length + 1);
		withKey[fields.length] = InvokerDocument.NAME_KEY;
		return withKey;
	}

	/**
	 * Reads only the invoker key, the invoker name, the owner and the ACL entries of the invokers with these invoker
	 * keys that the access condition of the user matches. A key that no invoker has and the key of an invoker without
	 * an access level for the user give nothing. The caller still examines the access level on the access rule of each
	 * invoker that this read gives.
	 *
	 * @param userId the ID of the OpenCelium user who downloads or deletes
	 * @param keys   the invoker keys
	 * @return the invoker key, the invoker name and the access rule of each matching invoker among the keys, in no
	 *         fixed order
	 */
	List<InvokerAccessIdentity> findAccessIdentitiesByKeys(String userId, Collection<String> keys) {
		return documents
			.findFields(InvokerDocument.class,
					new Criteria().andOperator(where(InvokerDocument.ID).in(keys), access.accessCondition(userId)),
					Sort.unsorted(), InvokerAccessIdentity.fields())
			.stream()
			.map(InvokerAccessIdentity::of)
			.toList();
	}

	/**
	 * Deletes the invokers among the keys on which the user has the access level {@link AccessLevel#DELETE}, in 1
	 * conditional delete: the invokers with a lower access level or none for the user and the keys that no invoker has
	 * stay out of it.
	 *
	 * @param userId the ID of the OpenCelium user who deletes
	 * @param keys   the invoker keys
	 * @return the number of deleted invokers; less than the number of keys for a key that no invoker has, for an
	 *         invoker on which the access level of the user is below {@code delete} or missing, and for an invoker that
	 *         another delete removed first
	 */
	long deleteWithAccessByKeys(String userId, Collection<String> keys) {
		return documents.delete(InvokerDocument.class, new Criteria().andOperator(where(InvokerDocument.ID).in(keys),
				access.accessCondition(userId, AccessLevel.DELETE)));
	}

	/**
	 * Reads only the invoker key, the invoker name, the name key and the revision number of each invoker that the
	 * OpenCelium user owns, without a condition of the access control, so that the parts of the invokers stay in the
	 * database. The order is the order of the name keys, and the invoker key breaks a tie.
	 *
	 * @param ownerId the ID of the OpenCelium user
	 * @return the fields of each invoker of the owner, in the order of the name keys; empty when the owner has none
	 */
	@Override
	public List<NameRevision> findNameRevisionsOfOwner(String ownerId) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.OWNER).is(ownerId), BY_NAME,
					NAME_REVISION_FIELDS)
			.stream()
			.map(InvokerRepository::nameRevision)
			.toList();
	}

	/**
	 * Reads only the invoker key, the invoker name, the name key and the revision number of the invoker with the key,
	 * only while the OpenCelium user owns it, without a condition of the access control.
	 *
	 * @param ownerId the ID of the OpenCelium user
	 * @param key     the invoker key
	 * @return the fields of the invoker; nothing when no invoker of the current tenant has the key or another
	 *         OpenCelium user owns it
	 */
	@Override
	public Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key) {
		return documents
			.findFields(InvokerDocument.class,
					where(InvokerDocument.ID).is(key).and(InvokerDocument.OWNER).is(ownerId), Sort.unsorted(),
					NAME_REVISION_FIELDS)
			.stream()
			.findFirst()
			.map(InvokerRepository::nameRevision);
	}

	/**
	 * Gives the invoker to the new owner with its invoker name and its revision number, in 1 conditional update: only
	 * while the old owner owns it. The update also removes the ACL entry for the new owner, and it keeps each other
	 * ACL entry and the parts.
	 *
	 * @param key        the invoker key
	 * @param ownerId    the ID of the OpenCelium user who owns the invoker
	 * @param newOwnerId the ID of the new owner
	 * @return {@code true} when the invoker moved; {@code false} when no invoker of the current tenant has the key or
	 *         the old owner does not own it any more
	 * @throws org.springframework.dao.DuplicateKeyException when the invoker matches the condition and the new owner
	 *                                                       has an invoker with its name key; nothing changes
	 */
	@Override
	public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
		return documents.update(InvokerDocument.class,
				where(InvokerDocument.ID).is(key).and(InvokerDocument.OWNER).is(ownerId),
				ownerChange(newOwnerId)) > 0;
	}

	/**
	 * Gives the invoker to the new owner with a new invoker name, in 1 conditional update: only while the old owner owns
	 * it and its stored revision is the revision that the caller read. The update writes the name in the document and
	 * in the parts, so that a read gives the new name, adds 1 to the revision number, and removes the ACL entry for the
	 * new owner. It keeps each other ACL entry and each other part.
	 *
	 * @param key        the invoker key
	 * @param ownerId    the ID of the OpenCelium user who owns the invoker
	 * @param revision   the revision number that the caller read; the invoker gets the next one
	 * @param newOwnerId the ID of the new owner
	 * @param name       the new invoker name
	 * @param nameKey    the name key of the new invoker name
	 * @return {@code true} when the invoker moved; {@code false} when no invoker of the current tenant has the key, the
	 *         old owner does not own it any more, or its stored revision is not the revision that the caller read
	 * @throws org.springframework.dao.DuplicateKeyException when the invoker matches the condition and the new owner
	 *                                                       has an invoker with the new name key; nothing changes
	 */
	@Override
	public boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
			String nameKey) {
		return documents.update(InvokerDocument.class,
				where(InvokerDocument.ID).is(key)
					.and(InvokerDocument.OWNER).is(ownerId)
					.and(InvokerDocument.REVISION).is(revision),
				ownerChange(newOwnerId).set(InvokerDocument.NAME, name)
					.set(InvokerDocument.NAME_KEY, nameKey)
					.set(InvokerDocument.REVISION, revision + 1)
					.set(InvokerStorageMapping.nameField(), name)) > 0;
	}

	private static Update ownerChange(String newOwnerId) {
		return new Update().set(InvokerDocument.OWNER, newOwnerId).pull(InvokerDocument.ACL,
				StoredAclForm.userEntry(newOwnerId));
	}

	/**
	 * Removes the ACL entry for the OpenCelium user from each invoker of the current tenant that has one, of each owner,
	 * in 1 update. The entry for each OpenCelium user and the entries of other OpenCelium users stay, and no revision
	 * number changes. The condition is on the user IDs of the ACL entries, which the index of the ACL entries holds.
	 *
	 * @param userId the ID of the OpenCelium user
	 */
	@Override
	public void removeUserEntries(String userId) {
		documents.update(InvokerDocument.class, where(InvokerDocument.ACL + "." + StoredAclForm.USER_ID).is(userId),
				new Update().pull(InvokerDocument.ACL, StoredAclForm.userEntry(userId)));
	}

	private static NameRevision nameRevision(Document fields) {
		return new NameRevision(fields.getString(InvokerDocument.ID), fields.getString(InvokerDocument.NAME),
				fields.getString(InvokerDocument.NAME_KEY),
				fields.get(InvokerDocument.REVISION, Number.class).longValue());
	}

}
