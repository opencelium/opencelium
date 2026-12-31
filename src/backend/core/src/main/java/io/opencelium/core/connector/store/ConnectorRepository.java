package io.opencelium.core.connector.store;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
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
import io.opencelium.core.variables.use.UsingConnector;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class ConnectorRepository implements MovableResources {

	/**
	 * The projection must have the name key too: the database then sorts the small fields only and not the whole
	 * documents.
	 */
	private static final Sort BY_NAME_KEY = Sort.by(Sort.Order.asc(ConnectorDocument.NAME_KEY));

	private static final String[] NAME_REVISION_FIELDS = { ConnectorDocument.NAME, ConnectorDocument.NAME_KEY,
			ConnectorDocument.REVISION };

	private final TenantDocuments documents;

	private final ResourceAccess access;

	ConnectorRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	void insert(ConnectorDocument connector) {
		documents.insert(connector);
	}

	/** The revision number is not enough in the condition: a change of an ACL entry keeps it. */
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
		if (fields.limits() == null) {
			change.unset(ConnectorDocument.LIMITS);
		}
		else {
			change.set(ConnectorDocument.LIMITS, fields.limits());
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
	 * The revision number is not enough in the condition: a change of an ACL entry or a move to a new owner can keep
	 * it, and the rule of a kept credential depends on the owner.
	 */
	Optional<ConnectorDocument> updateValues(String userId, String key, long revision,
			List<ConnectorDocument.StoredValue> values, boolean tlsCertificateCheck, List<String> addresses,
			ReplacedParts replaced, String owner, boolean endsMoveMark) {
		Update change = new Update().set(ConnectorDocument.VALUES, values)
			.set(ConnectorDocument.GLOBAL_VARIABLES, ConnectorDocument.globalVariablesOf(values))
			.set(ConnectorDocument.TLS_CERTIFICATE_CHECK, tlsCertificateCheck)
			.set(ConnectorDocument.ADDRESSES, addresses)
			.set(ConnectorDocument.REVISION, revision + 1)
			.unset(ConnectorDocument.TEST)
			// The rule of a kept credential does not count the values of the session, which are tokens too. Only this
			// removal keeps them from the new address or the new proxy of the change.
			.unset(ConnectorDocument.SESSION);
		if (replaced.proxy() != null) {
			change.set(ConnectorDocument.PROXY, replaced.proxy());
		}
		if (replaced.urlFingerprints() != null) {
			change.set(ConnectorDocument.URL_FINGERPRINTS, replaced.urlFingerprints());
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
	 * Keeps the test result and the connector session: their value IDs are of the replaced value, so nothing uses them.
	 * {@code owner} must be the sender: the condition on the owner takes the place of an access condition.
	 */
	boolean updateAddresses(String key, String owner, long revision, List<String> addresses) {
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						where(ConnectorDocument.OWNER).is(owner), where(ConnectorDocument.REVISION).is(revision),
						where(ConnectorDocument.MOVE_MARK).ne(true)),
				new Update().set(ConnectorDocument.ADDRESSES, addresses)
					.set(ConnectorDocument.REVISION, revision + 1)) > 0;
	}

	/**
	 * Keeps the revision number, as the writes of a connector session and of the ACL entries do: a test must not make
	 * the revision number that an HTTP client read old.
	 */
	boolean updateTest(String userId, String key, long revision, ConnectorDocument.StoredTest test) {
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EXECUTE),
						where(ConnectorDocument.REVISION).is(revision)),
				new Update().set(ConnectorDocument.TEST, test)) > 0;
	}

	/**
	 * With the revision number: a token that a test got with the old values must not come into a connector that a
	 * change gave a new address or a new proxy.
	 */
	boolean updateSession(String userId, String key, long revision, Document expected, Document session) {
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EXECUTE),
						where(ConnectorDocument.REVISION).is(revision), unchangedSession(expected)),
				new Update().set(ConnectorDocument.SESSION, session)) > 0;
	}

	/** Without the revision number: a change of only the name keeps the connector session and must not stop its end. */
	boolean unsetSession(String userId, String key, Document expected) {
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EXECUTE), unchangedSession(expected)),
				new Update().unset(ConnectorDocument.SESSION)) > 0;
	}

	/** With {@code null}, the condition matches a connector without a connector session. */
	private static Criteria unchangedSession(Document expected) {
		return where(ConnectorDocument.SESSION).is(expected);
	}

	/**
	 * Each access level matches, also {@code view}: the caller must examine the level, or its write must have the level
	 * in the condition.
	 */
	Optional<ConnectorDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key), access.accessCondition(userId)));
	}

	/** Without an access condition: a new value of a global variable applies to the connectors of each owner. */
	Optional<ConnectorDocument> findByKey(String key) {
		return documents.findOne(ConnectorDocument.class, where(ConnectorDocument.ID).is(key));
	}

	Optional<ConnectorDocument> findWithExecuteByKey(String userId, String key) {
		return documents.findOne(ConnectorDocument.class, new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
				access.accessCondition(userId, AccessLevel.EXECUTE)));
	}

	/**
	 * Without an access condition, which knows only the roles of the login: a run uses the access levels of the owner
	 * of the workflow, whoever starts it. {@code condition} must examine them.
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

	/** By the owner of the connector, and only of the connectors whose access rule passes the condition. */
	Map<String, Set<String>> findGlobalVariablesByAccess(Collection<String> keys, Predicate<AccessRule> condition) {
		Map<String, Set<String>> names = new HashMap<>();
		documents.forEachFields(ConnectorDocument.class, where(ConnectorDocument.ID).in(keys), found -> {
			List<String> ofTheConnector = found.getList(ConnectorDocument.GLOBAL_VARIABLES, String.class, List.of());
			if (!ofTheConnector.isEmpty() && condition.test(StoredAclMapping.toRule(found))) {
				names.computeIfAbsent(found.getString(ConnectorDocument.OWNER), _ -> new HashSet<>())
					.addAll(ofTheConnector);
			}
		}, ConnectorDocument.OWNER, ConnectorDocument.ACL, ConnectorDocument.GLOBAL_VARIABLES);
		return names;
	}

	/** Without an access condition: the caller must examine the access to each connector before. */
	void forEachRunFields(Collection<String> keys, Consumer<Document> action) {
		if (keys.isEmpty()) {
			return;
		}
		documents.forEachFields(ConnectorDocument.class, where(ConnectorDocument.ID).in(keys), action,
				ConnectorDocument.TENANT_ID, ConnectorDocument.OWNER, ConnectorDocument.VALUES,
				ConnectorDocument.ADDRESSES, ConnectorDocument.TIMEOUT_SECONDS, ConnectorDocument.TLS_CERTIFICATE_CHECK,
				ConnectorDocument.PROXY, ConnectorDocument.LIMITS);
	}

	/** Each access level matches, also {@code view}: the caller must examine the level. */
	List<ConnectorSummary> findSummariesWithAccessByKeys(String userId, Collection<String> keys) {
		return documents
			.findFields(ConnectorDocument.class,
					new Criteria().andOperator(where(ConnectorDocument.ID).in(keys), access.accessCondition(userId)),
					Sort.unsorted(), ConnectorSummary.fields())
			.stream()
			.map(ConnectorSummary::of)
			.toList();
	}

	Set<String> findKeysWithExecuteIn(String userId, Collection<String> keys) {
		return findFieldWithExecuteIn(userId, keys, ConnectorDocument.ID).stream()
			.map(fields -> fields.getString(ConnectorDocument.ID))
			.collect(Collectors.toUnmodifiableSet());
	}

	Map<String, String> findInvokerKeysWithExecuteIn(String userId, Collection<String> keys) {
		return invokerKeysOf(findFieldWithExecuteIn(userId, keys, ConnectorDocument.INVOKER));
	}

	Map<String, String> findInvokerKeysWithViewIn(String userId, Collection<String> keys) {
		return invokerKeysOf(findFieldIn(keys, access.accessCondition(userId), ConnectorDocument.INVOKER));
	}

	private static Map<String, String> invokerKeysOf(List<Document> connectors) {
		return connectors.stream()
			.collect(Collectors.toUnmodifiableMap(fields -> fields.getString(ConnectorDocument.ID),
					fields -> fields.getString(ConnectorDocument.INVOKER)));
	}

	private List<Document> findFieldWithExecuteIn(String userId, Collection<String> keys, String field) {
		return findFieldIn(keys, access.accessCondition(userId, AccessLevel.EXECUTE), field);
	}

	private List<Document> findFieldIn(Collection<String> keys, Criteria accessCondition, String field) {
		if (keys.isEmpty()) {
			return List.of();
		}
		return documents.findFields(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).in(keys), accessCondition),
				Sort.unsorted(), field);
	}

	/** Without an access condition: the caller must examine the access rule of the result. */
	Optional<StoredAcl> findStoredAccessByKey(String key) {
		return documents
			.findFields(ConnectorDocument.class, where(ConnectorDocument.ID).is(key), Sort.unsorted(),
					StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	boolean replaceAcl(String userId, String key, List<Document> expected, List<Document> entries) {
		// A connector without an ACL entry can have an empty list or no list.
		Criteria unchanged = expected.isEmpty()
				? new Criteria().orOperator(where(ConnectorDocument.ACL).is(List.of()),
						where(ConnectorDocument.ACL).is(null))
				: where(ConnectorDocument.ACL).is(expected);
		return documents.update(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.ADMIN), unchanged),
				new Update().set(ConnectorDocument.ACL, entries)) > 0;
	}

	/** The database examines the access level, so an unreadable ACL entry does not stop the delete. */
	Optional<String> findOwnerForDelete(String userId, String key) {
		return documents
			.findFields(ConnectorDocument.class,
					new Criteria().andOperator(where(ConnectorDocument.ID).is(key),
							access.accessCondition(userId, AccessLevel.DELETE)),
					Sort.unsorted(), ConnectorDocument.OWNER)
			.stream()
			.findFirst()
			.map(fields -> fields.getString(ConnectorDocument.OWNER));
	}

	/**
	 * 1 operation, so that the caller deletes the secrets of exactly the connector that went away, also when a change
	 * or another delete of it runs at the same time.
	 */
	Optional<ConnectorDocument> deleteWithAccessByKey(String userId, String key) {
		return documents.findAndDelete(ConnectorDocument.class, new Criteria().andOperator(
				where(ConnectorDocument.ID).is(key), access.accessCondition(userId, AccessLevel.DELETE)));
	}

	/** Without an access condition: a connector that the sender cannot see also uses its invoker. */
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

	List<UsingConnector> findReadableUsing(String userId, String globalVariable) {
		return documents
			.findFields(ConnectorDocument.class,
					new Criteria().andOperator(using(globalVariable), access.accessCondition(userId, AccessLevel.VIEW)),
					Sort.unsorted(), ConnectorDocument.NAME)
			.stream()
			.map(fields -> new UsingConnector(fields.getString(ConnectorDocument.ID),
					fields.getString(ConnectorDocument.NAME)))
			.toList();
	}

	long countNotReadableUsing(String userId, String globalVariable) {
		return documents.count(ConnectorDocument.class, new Criteria().andOperator(using(globalVariable),
				new Criteria().norOperator(access.accessCondition(userId, AccessLevel.VIEW))));
	}

	/** By the invoker key. Without an access condition, for the same reason as {@link #findByKey}. */
	Map<String, List<String>> findKeysByInvokerUsing(String globalVariable) {
		Map<String, List<String>> keys = new HashMap<>();
		documents.forEachFields(ConnectorDocument.class, using(globalVariable),
				found -> keys.computeIfAbsent(found.getString(ConnectorDocument.INVOKER), _ -> new ArrayList<>())
					.add(found.getString(ConnectorDocument.ID)),
				ConnectorDocument.INVOKER);
		return keys;
	}

	private static Criteria using(String globalVariable) {
		return where(ConnectorDocument.GLOBAL_VARIABLES).is(globalVariable);
	}

	List<ConnectorSummary> findListedSummariesOrderedByNameKey(String userId) {
		return summariesMatching(access.listCondition(userId));
	}

	/** Without an access condition: the caller must examine the access rule of each connector. */
	List<ConnectorSummary> findSummariesOrderedByNameKey() {
		return summariesMatching(new Criteria());
	}

	private List<ConnectorSummary> summariesMatching(Criteria condition) {
		return documents.findFields(ConnectorDocument.class, condition, BY_NAME_KEY, ConnectorSummary.fields())
			.stream()
			.map(ConnectorSummary::of)
			.toList();
	}

	@Override
	public boolean nameKeyInUse(String ownerId, String nameKey) {
		return documents.count(ConnectorDocument.class,
				where(ConnectorDocument.OWNER).is(ownerId).and(ConnectorDocument.NAME_KEY).is(nameKey)) > 0;
	}

	@Override
	public List<NameRevision> findNameRevisionsOfOwner(String ownerId) {
		return documents
			.findFields(ConnectorDocument.class, where(ConnectorDocument.OWNER).is(ownerId), BY_NAME_KEY,
					NAME_REVISION_FIELDS)
			.stream()
			.map(ConnectorRepository::nameRevision)
			.toList();
	}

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

	@Override
	public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
		return documents.update(ConnectorDocument.class,
				where(ConnectorDocument.ID).is(key).and(ConnectorDocument.OWNER).is(ownerId),
				ownerChange(newOwnerId)) > 0;
	}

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

	/**
	 * With the move mark: the new owner did not give the kept credentials, and without the mark it could send them to a
	 * system of its own.
	 */
	private static Update ownerChange(String newOwnerId) {
		return new Update().set(ConnectorDocument.OWNER, newOwnerId)
			.set(ConnectorDocument.MOVE_MARK, true)
			.pull(ConnectorDocument.ACL, StoredAclForm.userEntry(newOwnerId));
	}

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

	/** A part that is {@code null} stays as it is stored. */
	record ReplacedParts(ConnectorDocument.@Nullable StoredProxy proxy, @Nullable List<String> urlFingerprints) {

		ReplacedParts {
			urlFingerprints = urlFingerprints == null ? null : List.copyOf(urlFingerprints);
		}

	}

}
