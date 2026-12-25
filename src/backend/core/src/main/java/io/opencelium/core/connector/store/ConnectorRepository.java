package io.opencelium.core.connector.store;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.connector.shared.ConnectorFields;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.share.move.MovableResources;
import io.opencelium.core.share.move.NameRevision;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The connectors collection, limited to the connectors of the current tenant: each operation goes through the
 * tenant-document access, so a connector of another tenant looks like a connector that does not exist. The read of 1
 * connector carries the access condition of the access control, so the database returns a connector only for an
 * OpenCelium user with an access level on it, and the content of any other connector never leaves the database. The
 * list carries the list condition of the access control, the connectors that the user owns and the connectors with an
 * ACL entry for the user or for each OpenCelium user, also for the tenant admin. The list of each connector of the
 * tenant carries no condition, and the caller asks the access control for the access level of each connector. Both
 * lists read only the fields of a list entry, so that the values of the connectors stay in the database, and the
 * database orders the connectors by name key, which is the order of the connector names, not case-sensitive.
 * <p>
 * The change of the fields and the change of the values are each 1 conditional update with the access condition and the
 * revision number, so a change that another write overtakes matches nothing. Each gives the connector as it was before
 * its update, from the same operation of the database, so that the caller knows the connector session that its update
 * removed. The change of the values also needs the owner that the caller read: the rule of a kept credential depends on
 * the owner, and a move to a new owner can keep the revision number, so the revision number alone would let a change
 * pass that was examined for the old owner. The change of the values always removes the stored result of the last test
 * and the stored connector session in that update, and it replaces the proxy when the change gives one. The change of
 * the fields removes both when the caller says that the time limit changes, so that no result and no kept value
 * outlives the values, the proxy or the time limit that it came from.
 * <p>
 * The delete reads and deletes 1 connector in 1 operation with the access condition and the access level
 * {@code delete}, so that of 2 deletes of the same connector only 1 gets its document, and so its secret IDs. The search
 * for the invoker keys in use has no access condition either: it gives the invoker field of the connectors of each
 * owner and no other field. The search for the connector keys that a user can use in a workflow carries the access
 * condition for the access level {@code execute}, and it gives the connector keys and no other field. The search for
 * the invoker keys of these connectors has the same condition, and it gives the connector key and the invoker key. The
 * 2 reads for a run have no access condition, because the condition is for the sender of the request, and a run uses
 * the access levels of the owner of the workflow. The first one gives the invoker keys of the connectors whose access
 * rule passes the condition of the service, and the second one gives the data of a run, 1 connector at a time. The read
 * of the ACL entries has no access condition, and it gives only the owner and the ACL entries, because the service
 * examines the access level first. The write of the ACL entries replaces the whole list with the access condition for
 * the access level {@code admin}, only when the stored list is still the list that the caller read, and it never
 * changes the revision number.
 * <p>
 * The write of the result of a test, the write of the connector session and the removal of the connector session are
 * each 1 conditional update with the access condition for the access level {@code execute}, and each keeps the revision
 * number. The write of the result and the write of the connector session need the revision number that the test read.
 * The write and the removal of the connector session also need the stored connector session to be still the one that
 * the caller read or wrote, compared as the document that {@link ConnectorDocument.StoredSession#toDocument()} gives,
 * as the write of the ACL entries does for its list. The read of the connector for a test that needs the stored
 * connector session carries the same access condition.
 * <p>
 * The move of the connectors of a deleted OpenCelium user to a new owner and the removal of the ACL entries for that
 * OpenCelium user have no condition of the access control: only the delete of an OpenCelium user calls them, and its
 * sender has the access level {@code admin} on each connector of the tenant. A move reaches a connector only while the
 * old owner still owns it, so that a connector never moves 2 times, and it puts the move mark on the connector in the
 * same update. Only a change of the values that gives each kept credential again removes the mark; each other write
 * keeps it.
 */
@Repository
class ConnectorRepository implements MovableResources {

	/**
	 * The order of the name keys. The name key is in the projection of the list, so the database projects the
	 * documents before it sorts them, and the sort holds only the small fields of a list entry.
	 */
	private static final Sort BY_NAME_KEY = Sort.by(Sort.Order.asc(ConnectorDocument.NAME_KEY));

	/** The stored fields of a {@link NameRevision} without the connector key, which each read gives. */
	private static final String[] NAME_REVISION_FIELDS = { ConnectorDocument.NAME, ConnectorDocument.NAME_KEY,
			ConnectorDocument.REVISION };

	private final TenantDocuments documents;

	private final ResourceAccess access;

	ConnectorRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	/**
	 * @throws org.springframework.dao.DuplicateKeyException when the owner has a connector with the name key already
	 */
	void insert(ConnectorDocument connector) {
		documents.insert(connector);
	}

	/**
	 * Replaces the name, the name key, the description and the time limit, and adds 1 to the revision number, in 1
	 * conditional update: only when the user has the access level {@link AccessLevel#EDIT} on the connector and its
	 * stored revision number is the given one. A {@code null} description is removed, as a make of a connector without
	 * a description does not store the field. With {@code resetTest} the update also removes the result of the last
	 * test of the connector and its connector session. The owner, the ACL entries, the invoker, the values and the TLS
	 * certificate check stay. The unique index of the owner refuses the name key of another connector of the owner, so a
	 * name in use needs no read before the write.
	 *
	 * @param userId    the ID of the OpenCelium user who changes
	 * @param key       the connector key
	 * @param revision  the revision number that the caller read; the connector gets the next one
	 * @param fields    the fields after the change
	 * @param resetTest {@code true} removes the result of the last test of the connector and its connector session
	 * @return the connector as it was before the update, when a connector matched the condition and now has the fields;
	 *         nothing when no connector of the current tenant has the key, the user has no access level of at least
	 *         {@code edit} on it, or its stored revision number is not the given one
	 * @throws org.springframework.dao.DuplicateKeyException when the connector matches the condition and the name key
	 *                                                       is the name key of another connector of the owner
	 */
	Optional<ConnectorDocument> updateFields(String userId, String key, long revision, ConnectorFields fields,
			boolean resetTest) {
		Update change = new Update().set(ConnectorDocument.NAME, fields.name())
			.set(ConnectorDocument.NAME_KEY, ConnectorDocument.nameKeyOf(fields.name()))
			.set(ConnectorDocument.TIMEOUT_SECONDS, fields.timeoutSeconds())
			.set(ConnectorDocument.REVISION, revision + 1);
		if (fields.description() == null) {
			change.unset(ConnectorDocument.DESCRIPTION);
		}
		else {
			change.set(ConnectorDocument.DESCRIPTION, fields.description());
		}
		if (resetTest) {
			change.unset(ConnectorDocument.TEST).unset(ConnectorDocument.SESSION);
		}
		return documents.findAndModify(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EDIT),
						where(ConnectorDocument.REVISION).is(revision)),
				change);
	}

	/**
	 * Replaces the values, the TLS certificate check and the accepted addresses, and the proxy when the caller gives
	 * one, removes the result of the last test and the connector session, and adds 1 to the revision number, in 1
	 * conditional update: only when the user has the access level {@link AccessLevel#EDIT} on the connector, its owner
	 * is the given one and its stored revision number is the given one. With {@code endsMoveMark} the update also
	 * removes the move mark.
	 *
	 * @param userId              the ID of the OpenCelium user who changes
	 * @param key                 the connector key
	 * @param revision            the revision number that the caller read; the connector gets the next one
	 * @param values              the values after the change
	 * @param tlsCertificateCheck the TLS certificate check after the change
	 * @param addresses           the accepted addresses after the change, each as {@code scheme://host:port}
	 * @param proxy               the proxy after the change; {@code null} keeps the stored proxy, and the update does
	 *                            not set the field
	 * @param owner               the ID of the owner that the caller read, for which it examined the kept credentials
	 * @param endsMoveMark        {@code true} when the change gives each kept credential again
	 * @return the connector as it was before the update, when a connector matched the condition and now has the values;
	 *         nothing when no connector of the current tenant has the key, the user has no access level of at least
	 *         {@code edit} on it, the connector moved to another owner, or its stored revision number is not the given
	 *         one
	 */
	Optional<ConnectorDocument> updateValues(String userId, String key, long revision,
			List<ConnectorDocument.StoredValue> values, boolean tlsCertificateCheck, List<String> addresses,
			ConnectorDocument.StoredProxy proxy, String owner, boolean endsMoveMark) {
		Update change = new Update().set(ConnectorDocument.VALUES, values)
			.set(ConnectorDocument.TLS_CERTIFICATE_CHECK, tlsCertificateCheck)
			.set(ConnectorDocument.ADDRESSES, addresses)
			.set(ConnectorDocument.REVISION, revision + 1)
			.unset(ConnectorDocument.TEST)
			.unset(ConnectorDocument.SESSION);
		if (proxy != null) {
			change.set(ConnectorDocument.PROXY, proxy);
		}
		if (endsMoveMark) {
			change.unset(ConnectorDocument.MOVE_MARK);
		}
		return documents.findAndModify(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EDIT), where(ConnectorDocument.OWNER).is(owner),
						where(ConnectorDocument.REVISION).is(revision)),
				change);
	}

	/**
	 * Replaces the result of the last test, in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#EXECUTE} on the connector and its stored revision number is the given one. The update keeps the
	 * revision number, because the result is no change of the connector. A change of the connector adds 1 to the
	 * revision number, so a change during the test makes this update match nothing.
	 *
	 * @param userId   the ID of the OpenCelium user who tested the connector
	 * @param key      the connector key
	 * @param revision the revision number of the connector when the test read it
	 * @param test     the result of the test with the revision number of the invoker at its start
	 * @return {@code true} when a connector matched the condition and now has the result; {@code false} when no
	 *         connector of the current tenant has the key, the user has no access level of at least {@code execute} on
	 *         it, or its stored revision number is not the given one
	 */
	boolean updateTest(String userId, String key, long revision, ConnectorDocument.StoredTest test) {
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EXECUTE),
						where(ConnectorDocument.REVISION).is(revision)),
				new Update().set(ConnectorDocument.TEST, test)) > 0;
	}

	/**
	 * Replaces the connector session, in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#EXECUTE} on the connector, its stored revision number is the given one, and its stored
	 * connector session is the expected one. The update keeps the revision number, because a kept value is no change of
	 * the connector. A change of the connector adds 1 to the revision number, so a change during the test makes this
	 * update match nothing, and another write of the connector session makes it match nothing too.
	 *
	 * @param userId   the ID of the OpenCelium user who tested the connector
	 * @param key      the connector key
	 * @param revision the revision number of the connector when the test read it
	 * @param expected the stored connector session that the caller read, as the document that its stored form gives;
	 *                 {@code null} for a connector without a connector session
	 * @param session  the connector session after the write, as the document that its stored form gives
	 * @return {@code true} when a connector matched the condition and now has the connector session; {@code false} when
	 *         no connector of the current tenant has the key, the user has no access level of at least {@code execute}
	 *         on it, its stored revision number is not the given one, or its stored connector session is not the
	 *         expected one
	 */
	boolean updateSession(String userId, String key, long revision, Document expected, Document session) {
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EXECUTE),
						where(ConnectorDocument.REVISION).is(revision), unchangedSession(expected)),
				new Update().set(ConnectorDocument.SESSION, session)) > 0;
	}

	/**
	 * Removes the connector session, in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#EXECUTE} on the connector and its stored connector session is the expected one. The update
	 * keeps the revision number, as the write of the connector session does. It needs no revision number: a change that
	 * keeps the connector session, for example of the name, does not stop it, and a change that removes the connector
	 * session leaves nothing to match.
	 *
	 * @param userId   the ID of the OpenCelium user who tested the connector
	 * @param key      the connector key
	 * @param expected the stored connector session that the caller wrote, as the document that its stored form gives
	 * @return {@code true} when the connector session is removed; {@code false} when no connector of the current tenant
	 *         has the key, the user has no access level of at least {@code execute} on it, or its stored connector
	 *         session is not the expected one
	 */
	boolean unsetSession(String userId, String key, Document expected) {
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EXECUTE), unchangedSession(expected)),
				new Update().unset(ConnectorDocument.SESSION)) > 0;
	}

	/** The condition that the stored connector session is the expected one; no connector session when it is null. */
	private static Criteria unchangedSession(Document expected) {
		return where(ConnectorDocument.SESSION).is(expected);
	}

	/**
	 * Reads the whole connector, with its owner and its ACL entries, only when the access condition of the user
	 * matches. The caller still examines the access level of the user on the owner and the ACL entries that this read
	 * gives.
	 *
	 * @param userId the ID of the OpenCelium user who reads
	 * @param key    the connector key
	 * @return the connector with the key when the OpenCelium user has an access level on it; nothing for a key that no
	 *         connector of the current tenant has and for a connector without an access level for the user
	 */
	Optional<ConnectorDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key), access.accessCondition(userId)));
	}

	/**
	 * Reads the whole connector only when the user has the access level {@link AccessLevel#EXECUTE} on it, with the same
	 * condition that the write of the result of a test and the write of the connector session carry.
	 *
	 * @param userId the ID of the OpenCelium user who tests the connector
	 * @param key    the connector key
	 * @return the connector with the key; nothing for a key that no connector of the current tenant has and for a
	 *         connector on which the user has no access level of at least {@code execute}
	 */
	Optional<ConnectorDocument> findWithExecuteByKey(String userId, String key) {
		return documents.findOne(ConnectorDocument.class, new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
				access.accessCondition(userId, AccessLevel.EXECUTE)));
	}

	/**
	 * Reads only the owner, the ACL entries and the invoker key of the connectors with these keys, and keeps only the
	 * invoker key. The query has no condition of the access control: the given condition decides on the access rule of
	 * each connector.
	 *
	 * @param keys      the connector keys to look for; no key makes no query
	 * @param condition decides from the owner and the ACL entries if the result has the connector
	 * @return the invoker key of each connector of the current tenant among the keys that passes the condition, by
	 *         connector key; empty when there is none
	 * @throws IllegalStateException when a stored ACL entry of one of the connectors is unreadable, as
	 *                               {@link StoredAclMapping#toRule} says
	 */
	Map<String, String> findInvokerKeysByAccess(Collection<String> keys, Predicate<AccessRule> condition) {
		Map<String, String> invokerKeys = new HashMap<>();
		if (keys.isEmpty()) {
			return invokerKeys;
		}
		documents.forEachFields(ConnectorDocument.class, where(ConnectorDocument.ID).in(keys), found -> {
			if (condition.test(StoredAclMapping.toRule(found))) {
				invokerKeys.put(found.getString(ConnectorDocument.ID), found.getString(ConnectorDocument.INVOKER));
			}
		}, ConnectorDocument.OWNER, ConnectorDocument.ACL, ConnectorDocument.INVOKER);
		return invokerKeys;
	}

	/**
	 * Gives the fields that a run needs of the connectors with these keys to the action, 1 connector at a time and in no
	 * order, because the values of 1 connector can have some megabytes. The read has no condition of the access control and
	 * gives no owner and no ACL entry, so the caller must have examined the access to each connector before.
	 *
	 * @param keys   the connector keys; no key makes no query
	 * @param action gets the key, the tenant ID, the values, the accepted addresses, the time limit, the TLS certificate
	 *               check and the proxy of each connector of the current tenant among the keys, as the database gives them
	 *               back
	 */
	void forEachRunFields(Collection<String> keys, Consumer<Document> action) {
		if (keys.isEmpty()) {
			return;
		}
		documents.forEachFields(ConnectorDocument.class, where(ConnectorDocument.ID).in(keys), action,
				ConnectorDocument.TENANT_ID, ConnectorDocument.VALUES, ConnectorDocument.ADDRESSES,
				ConnectorDocument.TIMEOUT_SECONDS, ConnectorDocument.TLS_CERTIFICATE_CHECK, ConnectorDocument.PROXY);
	}

	/**
	 * Reads only the fields of a list entry, with the owner and the ACL entries, of the connectors with these keys that
	 * the access condition of the user matches. A key that no connector has and the key of a connector without an
	 * access level for the user give nothing. The caller still examines the access level on the access rule of each
	 * connector that this read gives.
	 *
	 * @param userId the ID of the OpenCelium user who deletes
	 * @param keys   the connector keys
	 * @return the summary of each matching connector among the keys, in no fixed order
	 */
	List<ConnectorSummary> findSummariesWithAccessByKeys(String userId, Collection<String> keys) {
		return documents
			.findFields(ConnectorDocument.class,
					new Criteria().andOperator(where(ConnectorDocument.ID).in(keys), access.accessCondition(userId)),
					Sort.unsorted(), ConnectorSummary.fields())
			.stream()
			.map(ConnectorSummary::of)
			.toList();
	}

	/**
	 * Reads only the connector keys of the list on which the user has the access level {@link AccessLevel#EXECUTE}. The
	 * database examines the access level, so the owner, the ACL entries and each other field stay there.
	 *
	 * @param userId the ID of the OpenCelium user who uses the connectors
	 * @param keys   the connector keys to look for
	 * @return the keys of the list whose connector gives the user an access level of at least {@code execute}; empty
	 *         when no connector of the current tenant does
	 */
	Set<String> findKeysWithExecuteIn(String userId, Collection<String> keys) {
		return findFieldWithExecuteIn(userId, keys, ConnectorDocument.ID).stream()
			.map(fields -> fields.getString(ConnectorDocument.ID))
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Reads only the connector key and the invoker key of each connector of the list on which the user has the access level
	 * {@link AccessLevel#EXECUTE}. The database examines the access level, as {@link #findKeysWithExecuteIn} says.
	 *
	 * @param userId the ID of the OpenCelium user who uses the connectors
	 * @param keys   the connector keys to look for
	 * @return the invoker key of each connector that gives the user an access level of at least {@code execute}, by
	 *         connector key; empty when no connector of the current tenant does
	 */
	Map<String, String> findInvokerKeysWithExecuteIn(String userId, Collection<String> keys) {
		return findFieldWithExecuteIn(userId, keys, ConnectorDocument.INVOKER).stream()
			.collect(Collectors.toUnmodifiableMap(fields -> fields.getString(ConnectorDocument.ID),
					fields -> fields.getString(ConnectorDocument.INVOKER)));
	}

	/** The connector key and 1 field of each connector of the list with {@code execute}, without a query for no key. */
	private List<Document> findFieldWithExecuteIn(String userId, Collection<String> keys, String field) {
		if (keys.isEmpty()) {
			return List.of();
		}
		return documents.findFields(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).in(keys),
						access.accessCondition(userId, AccessLevel.EXECUTE)),
				Sort.unsorted(), field);
	}

	/**
	 * Reads only the owner and the ACL entries, so that the values of the connector stay in the database, and keeps the
	 * ACL entries as the database stores them, for {@link #replaceAcl}. The read has no condition on the owner, because
	 * the access rule of the connector decides who has access: the caller examines it.
	 *
	 * @param key the connector key
	 * @return the owner and the ACL entries as the model and as stored; nothing for a key that no connector of the
	 *         current tenant has
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	Optional<StoredAcl> findStoredAccessByKey(String key) {
		return documents
			.findFields(ConnectorDocument.class, where(ConnectorDocument.ID).is(key), Sort.unsorted(),
					StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	/**
	 * Replaces the list of ACL entries of the connector in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#ADMIN} on the connector and the stored list is equal to the list that the caller read, in each
	 * entry, each field and the order. Thus the write keeps the access level that the caller examined: a write that
	 * changed the list in between, or an access level of the user that dropped, makes the update match nothing. It
	 * never changes the revision number.
	 *
	 * @param userId   the ID of the OpenCelium user who changes the list
	 * @param key      the connector key
	 * @param expected the stored entries that the caller read; empty for a connector with no entry, also a connector
	 *                 that has no stored list
	 * @param entries  the new stored entries
	 * @return {@code true} when the list is replaced; {@code false} when no connector has the key, the access level of
	 *         the user on it is below {@code admin} or missing, or the stored list is not the expected one
	 */
	boolean replaceAcl(String userId, String key, List<Document> expected, List<Document> entries) {
		Criteria unchanged = expected.isEmpty()
				? new Criteria().orOperator(where(ConnectorDocument.ACL).is(List.of()),
						where(ConnectorDocument.ACL).is(null))
				: where(ConnectorDocument.ACL).is(expected);
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.ADMIN), unchanged),
				new Update().set(ConnectorDocument.ACL, entries)) > 0;
	}

	/**
	 * Reads and deletes the connector in 1 operation, only when the user has the access level
	 * {@link AccessLevel#DELETE} on it.
	 *
	 * @param userId the ID of the OpenCelium user who deletes
	 * @param key    the connector key
	 * @return the deleted connector, with the secret IDs of its values; nothing when no connector of the current tenant
	 *         has the key or the user has no access level of at least {@code delete} on it
	 */
	Optional<ConnectorDocument> deleteWithAccessByKey(String userId, String key) {
		return documents.findAndDelete(ConnectorDocument.class, new Criteria().andOperator(
				where(ConnectorDocument.ID).is(key), access.accessCondition(userId, AccessLevel.DELETE)));
	}

	/**
	 * Reads only the invoker key of each connector of the current tenant whose invoker key is in the list. It carries no
	 * access condition, so a connector of each owner counts, and it reads no other field of a connector, so a value, a
	 * secret ID and an ACL entry stay in the database. The index of the tenant and the invoker key serves the read.
	 *
	 * @param invokerKeys the invoker keys to look for
	 * @return the invoker keys of the list that a connector of the current tenant has, each 1 time; empty when no
	 *         connector has one
	 */
	Set<String> findInvokerKeysIn(Collection<String> invokerKeys) {
		if (invokerKeys.isEmpty()) {
			return Set.of();
		}
		return documents
			.findFields(ConnectorDocument.class, where(ConnectorDocument.INVOKER).in(invokerKeys), Sort.unsorted(),
					ConnectorDocument.INVOKER)
			.stream()
			.map(fields -> fields.getString(ConnectorDocument.INVOKER))
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Reads only the fields of a list entry, with the owner and the ACL entries, of each connector that the list
	 * condition of the user matches: the connectors that the user owns and the connectors with an ACL entry for the
	 * user or for each OpenCelium user, also for the tenant admin. The database orders them by name key, without a
	 * collation, so it compares the name keys by their code points. It does not order connectors with the same name key
	 * of different owners; the caller does.
	 *
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the summary of each matching connector, in the order of the name keys; empty when no connector matches
	 * @throws IllegalStateException when a stored ACL entry of a matching connector is unreadable, as
	 *                               {@link StoredAclMapping#toRule} says
	 */
	List<ConnectorSummary> findListedSummariesOrderedByNameKey(String userId) {
		return summariesMatching(access.listCondition(userId));
	}

	/**
	 * Reads the summary of each connector of the current tenant, of each owner, as
	 * {@link #findListedSummariesOrderedByNameKey} does, without a condition of the access control. The caller asks the
	 * access control for the access level of each summary.
	 *
	 * @return the summary of each connector of the current tenant, in the order of the name keys; empty when the tenant
	 *         has none
	 * @throws IllegalStateException when a stored ACL entry of a connector is unreadable, as
	 *                               {@link StoredAclMapping#toRule} says
	 */
	List<ConnectorSummary> findSummariesOrderedByNameKey() {
		return summariesMatching(new Criteria());
	}

	private List<ConnectorSummary> summariesMatching(Criteria condition) {
		return documents.findFields(ConnectorDocument.class, condition, BY_NAME_KEY, ConnectorSummary.fields())
			.stream()
			.map(ConnectorSummary::of)
			.toList();
	}

	/**
	 * @param ownerId the ID of the OpenCelium user
	 * @param nameKey the name key of a connector name
	 * @return {@code true} when a connector of the owner has the name key
	 */
	@Override
	public boolean nameKeyInUse(String ownerId, String nameKey) {
		return documents.count(ConnectorDocument.class,
				where(ConnectorDocument.OWNER).is(ownerId).and(ConnectorDocument.NAME_KEY).is(nameKey)) > 0;
	}

	/**
	 * Reads only the connector key, the connector name, the name key and the revision number of each connector that the
	 * OpenCelium user owns, without a condition of the access control, so that the values of the connectors stay in the
	 * database.
	 *
	 * @param ownerId the ID of the OpenCelium user
	 * @return the fields of each connector of the owner, in the order of the name keys; empty when the owner has none
	 */
	@Override
	public List<NameRevision> findNameRevisionsOfOwner(String ownerId) {
		return documents
			.findFields(ConnectorDocument.class, where(ConnectorDocument.OWNER).is(ownerId), BY_NAME_KEY,
					NAME_REVISION_FIELDS)
			.stream()
			.map(ConnectorRepository::nameRevision)
			.toList();
	}

	/**
	 * Reads only the connector key, the connector name, the name key and the revision number of the connector with the
	 * key, only while the OpenCelium user owns it, without a condition of the access control.
	 *
	 * @param ownerId the ID of the OpenCelium user
	 * @param key     the connector key
	 * @return the fields of the connector; nothing when no connector of the current tenant has the key or another
	 *         OpenCelium user owns it
	 */
	@Override
	public Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key) {
		return documents
			.findFields(ConnectorDocument.class,
					where(ConnectorDocument.ID).is(key).and(ConnectorDocument.OWNER).is(ownerId), Sort.unsorted(),
					NAME_REVISION_FIELDS)
			.stream()
			.findFirst()
			.map(ConnectorRepository::nameRevision);
	}

	/**
	 * Gives the connector to the new owner with its connector name and its revision number, in 1 conditional update:
	 * only while the old owner owns it. The update also puts the move mark on the connector and removes the ACL entry
	 * for the new owner. It keeps each other ACL entry and each other field.
	 *
	 * @param key        the connector key
	 * @param ownerId    the ID of the OpenCelium user who owns the connector
	 * @param newOwnerId the ID of the new owner
	 * @return {@code true} when the connector moved; {@code false} when no connector of the current tenant has the key
	 *         or the old owner does not own it any more
	 * @throws org.springframework.dao.DuplicateKeyException when the connector matches the condition and the new owner
	 *                                                       has a connector with its name key; nothing changes
	 */
	@Override
	public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
		return documents.update(ConnectorDocument.class,
				where(ConnectorDocument.ID).is(key).and(ConnectorDocument.OWNER).is(ownerId),
				ownerChange(newOwnerId)) > 0;
	}

	/**
	 * Gives the connector to the new owner with a new connector name, in 1 conditional update: only while the old owner
	 * owns it and its stored revision number is the one that the caller read. The update also adds 1 to the revision
	 * number, puts the move mark on the connector and removes the ACL entry for the new owner. It keeps each other ACL
	 * entry and each other field.
	 *
	 * @param key        the connector key
	 * @param ownerId    the ID of the OpenCelium user who owns the connector
	 * @param revision   the revision number that the caller read; the connector gets the next one
	 * @param newOwnerId the ID of the new owner
	 * @param name       the new connector name
	 * @param nameKey    the name key of the new connector name
	 * @return {@code true} when the connector moved; {@code false} when no connector of the current tenant has the key,
	 *         the old owner does not own it any more, or its stored revision number is not the one that the caller read
	 * @throws org.springframework.dao.DuplicateKeyException when the connector matches the condition and the new owner
	 *                                                       has a connector with the new name key; nothing changes
	 */
	@Override
	public boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
			String nameKey) {
		return documents.update(ConnectorDocument.class,
				where(ConnectorDocument.ID).is(key)
					.and(ConnectorDocument.OWNER).is(ownerId)
					.and(ConnectorDocument.REVISION).is(revision),
				ownerChange(newOwnerId).set(ConnectorDocument.NAME, name)
					.set(ConnectorDocument.NAME_KEY, nameKey)
					.set(ConnectorDocument.REVISION, revision + 1)) > 0;
	}

	private static Update ownerChange(String newOwnerId) {
		return new Update().set(ConnectorDocument.OWNER, newOwnerId)
			.set(ConnectorDocument.MOVE_MARK, true)
			.pull(ConnectorDocument.ACL, StoredAclForm.userEntry(newOwnerId));
	}

	/**
	 * Removes the ACL entry for the OpenCelium user from each connector of the current tenant that has one, of each
	 * owner, in 1 update. The entry for each OpenCelium user and the entries of other OpenCelium users stay, and no
	 * revision number changes. The condition is on the user IDs of the ACL entries, which the index of the ACL entries
	 * holds.
	 *
	 * @param userId the ID of the OpenCelium user
	 */
	@Override
	public void removeUserEntries(String userId) {
		documents.update(ConnectorDocument.class,
				where(ConnectorDocument.ACL + "." + StoredAclForm.USER_ID).is(userId),
				new Update().pull(ConnectorDocument.ACL, StoredAclForm.userEntry(userId)));
	}

	private static NameRevision nameRevision(Document fields) {
		return new NameRevision(fields.getString(ConnectorDocument.ID), fields.getString(ConnectorDocument.NAME),
				fields.getString(ConnectorDocument.NAME_KEY),
				fields.get(ConnectorDocument.REVISION, Number.class).longValue());
	}

}
