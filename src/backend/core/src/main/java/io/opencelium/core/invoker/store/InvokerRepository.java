package io.opencelium.core.invoker.store;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The invokers collection, limited to the invokers of the current tenant: each operation goes through the
 * tenant-document access, so an invoker of another tenant looks like an invoker that does not exist. A condition that
 * limits an operation to the invokers that a caller can reach is part of the method, and no caller can leave it out.
 * The read for the edit part and the delete reach an invoker only for its owner. The list, the read of 1 invoker, and
 * the download reach the invokers that the access condition of the access control matches for the user ID that the
 * caller gives: the database returns nothing for an invoker without an access level, so that its model never leaves
 * the database, as for a key that no invoker has, and then the service asks the access control for the access level
 * of each invoker. The 1 exception is the read and the write of the ACL entries, which reach an invoker of any owner,
 * because the service examines the access level first, with the owner and the ACL entries that it reads. A read of
 * the invoker keys and the invoker names gives only these 2 fields, and a read of the summaries gives only the fields
 * of the list, so that the parts of the invokers stay in the database. A list is in the order of the name keys, and the
 * invoker key breaks a tie, so that the list and the download of all invokers have 1 order. The write of the ACL
 * entries replaces the whole list, only when the stored list is still the list that the caller read, and it never
 * changes the revision number.
 */
@Repository
class InvokerRepository {

	/** The order of the name keys, which is the order of the invoker names, not case-sensitive, and the invoker key. */
	private static final Sort BY_NAME = Sort.by(Sort.Order.asc(InvokerDocument.NAME_KEY),
			Sort.Order.asc(InvokerDocument.ID));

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
	boolean nameKeyInUse(String ownerId, String nameKey) {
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
	 * is 1 less than the revision of the replacement.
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
				new Update().set(InvokerDocument.NAME, replacement.name())
					.set(InvokerDocument.NAME_KEY, replacement.nameKey())
					.set(InvokerDocument.REVISION, replacement.revision())
					.set(InvokerDocument.INVOKER, replacement.invoker())) > 0;
	}

	/**
	 * @param key     the invoker key
	 * @param ownerId the ID of the OpenCelium user who reads
	 * @return the invoker with the key when the OpenCelium user is its owner; nothing for a key that no invoker has and
	 *         for the invoker of another owner
	 */
	Optional<InvokerDocument> findOfOwner(String key, String ownerId) {
		return documents.findOne(InvokerDocument.class,
				where(InvokerDocument.ID).is(key).and(InvokerDocument.OWNER).is(ownerId));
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
	 * Reads only the owner and the ACL entries, so that the parts of the invoker stay in the database. The read has no
	 * condition on the owner, because the access rule of the invoker decides who has access: the caller examines it.
	 *
	 * @param key the invoker key
	 * @return the owner and the ACL entries of the invoker with the key, of any owner in the current tenant; nothing
	 *         for a key that no invoker of the current tenant has
	 */
	Optional<AccessRule> findAccessRuleByKey(String key) {
		return findStoredAccessByKey(key).map(StoredAccess::rule);
	}

	/**
	 * Reads the owner and the ACL entries as {@link #findAccessRuleByKey} does, and keeps the ACL entries as the
	 * database stores them, for {@link #replaceAcl}.
	 *
	 * @param key the invoker key
	 * @return the owner and the ACL entries as the model and as stored; nothing for a key that no invoker of the current
	 *         tenant has
	 */
	Optional<StoredAccess> findStoredAccessByKey(String key) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).is(key), Sort.unsorted(),
					AclStorageMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAccess::of);
	}

	/**
	 * Replaces the list of ACL entries in 1 conditional update: only when the stored list is equal to the list that the
	 * caller read, in each entry, each field and the order. Thus the write keeps the access level that the caller
	 * examined: the owner does not change, so an unchanged list gives each OpenCelium user the same access level. A
	 * write that changed the list in between makes the update match nothing. It never changes the revision number.
	 *
	 * @param key      the invoker key
	 * @param expected the stored entries that the caller read; empty for an invoker with no entry, also an invoker that
	 *                 has no stored list
	 * @param entries  the new stored entries
	 * @return {@code true} when the list is replaced; {@code false} when no invoker has the key, or the stored list is
	 *         not the expected one
	 */
	boolean replaceAcl(String key, List<Document> expected, List<Document> entries) {
		Criteria unchanged = expected.isEmpty()
				? new Criteria().orOperator(where(InvokerDocument.ACL).is(List.of()),
						where(InvokerDocument.ACL).is(null))
				: where(InvokerDocument.ACL).is(expected);
		return documents.update(InvokerDocument.class,
				new Criteria().andOperator(where(InvokerDocument.ID).is(key), unchanged),
				new Update().set(InvokerDocument.ACL, entries)) > 0;
	}

	/**
	 * Reads only the revision number, so that the parts of the invoker stay in the database.
	 *
	 * @param key     the invoker key
	 * @param ownerId the ID of the OpenCelium user who reads
	 * @return the revision number of the invoker with the key when the OpenCelium user is its owner; nothing for a key
	 *         that no invoker has and for the invoker of another owner
	 */
	OptionalLong findRevisionOfOwner(String key, String ownerId) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).is(key).and(InvokerDocument.OWNER).is(ownerId),
					Sort.unsorted(), InvokerDocument.REVISION)
			.stream()
			.mapToLong(fields -> fields.get(InvokerDocument.REVISION, Number.class).longValue())
			.findFirst();
	}

	/**
	 * Reads only the invoker key and the invoker name of each invoker that the access condition of the user matches.
	 * The database orders them by name key, which is the order of the invoker names, not case-sensitive: without a
	 * collation it compares the name keys by their code points. The invoker key breaks a tie between 2 invokers with
	 * the same name key of different owners.
	 *
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the invoker key and the invoker name of each matching invoker, in the order of the name keys; empty when
	 *         no invoker matches
	 */
	List<InvokerIdentity> findIdentitiesWithAccessOrderedByName(String userId) {
		return documents
			.findFields(InvokerDocument.class, access.accessCondition(userId), BY_NAME,
					withSortKey(InvokerDocument.NAME))
			.stream()
			.map(InvokerIdentity::of)
			.toList();
	}

	/**
	 * Reads only the fields of the summary of each invoker that the access condition of the user matches, with the
	 * owner and the ACL entries. The order is the same as in {@link #findIdentitiesWithAccessOrderedByName}. Of the
	 * operations, the database gives only their IDs, so that the requests, the responses and the bodies of the
	 * operations stay in the database.
	 *
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the summary of each matching invoker, in the order of the name keys; empty when no invoker matches
	 */
	List<InvokerSummary> findSummariesWithAccessOrderedByName(String userId) {
		return documents
			.findFields(InvokerDocument.class, access.accessCondition(userId), BY_NAME,
					withSortKey(InvokerStorageMapping.summaryFields()))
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
	 * @param userId the ID of the OpenCelium user who downloads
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
	 * Reads only the invoker key and the invoker name of the invokers of the owner with these invoker keys.
	 *
	 * @param keys    the invoker keys
	 * @param ownerId the ID of the OpenCelium user
	 * @return the invoker key and the invoker name of each invoker of the owner among the keys, in no fixed order; a
	 *         key that no invoker has and the key of the invoker of another owner give nothing
	 */
	List<InvokerIdentity> findIdentitiesOfOwnerByKeys(Collection<String> keys, String ownerId) {
		return documents.findFields(InvokerDocument.class, ofOwnerByKeys(keys, ownerId), Sort.unsorted(),
				InvokerDocument.NAME)
			.stream()
			.map(InvokerIdentity::of)
			.toList();
	}

	/**
	 * @param keys    the invoker keys
	 * @param ownerId the ID of the OpenCelium user
	 * @return the number of invokers of the owner among the keys; a key that no invoker has and the key of the invoker
	 *         of another owner count nothing
	 */
	long countOfOwnerByKeys(Collection<String> keys, String ownerId) {
		return documents.count(InvokerDocument.class, ofOwnerByKeys(keys, ownerId));
	}

	/**
	 * Deletes the invokers of the owner among the keys in 1 conditional delete, with the same condition as
	 * {@link #countOfOwnerByKeys} and {@link #findIdentitiesOfOwnerByKeys}: the invokers of other owners and the keys
	 * that no invoker has stay out of it. The 3 share 1 condition, so a failed count always finds an unknown key.
	 *
	 * @param keys    the invoker keys
	 * @param ownerId the ID of the OpenCelium user who deletes
	 * @return the number of deleted invokers; less than the number of keys for a key that no invoker has, for the invoker
	 *         of another owner, and for an invoker that another delete removed first
	 */
	long deleteOfOwnerByKeys(Collection<String> keys, String ownerId) {
		return documents.delete(InvokerDocument.class, ofOwnerByKeys(keys, ownerId));
	}

	private static Criteria ofOwnerByKeys(Collection<String> keys, String ownerId) {
		return where(InvokerDocument.ID).in(keys).and(InvokerDocument.OWNER).is(ownerId);
	}

}
