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
 * A read with no owner and no condition of {@link ResourceAccess} reaches the invokers of each owner of the tenant: the
 * caller must examine the access, or its request must need no access level on the invoker.
 */
@Repository
class InvokerRepository implements MovableResources {

	private static final Sort BY_NAME = Sort.by(Sort.Order.asc(InvokerDocument.NAME_KEY),
			Sort.Order.asc(InvokerDocument.ID));

	private static final String[] NAME_REVISION_FIELDS = { InvokerDocument.NAME, InvokerDocument.NAME_KEY,
			InvokerDocument.REVISION };

	private final TenantDocuments documents;

	private final ResourceAccess access;

	InvokerRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	void insert(InvokerDocument invoker) {
		documents.insert(invoker);
	}

	@Override
	public boolean nameKeyInUse(String ownerId, String nameKey) {
		return documents.count(InvokerDocument.class,
				where(InvokerDocument.OWNER).is(ownerId).and(InvokerDocument.NAME_KEY).is(nameKey)) > 0;
	}

	Optional<InvokerDocument> findOfOwnerByNameKey(String ownerId, String nameKey) {
		return documents.findOne(InvokerDocument.class,
				where(InvokerDocument.OWNER).is(ownerId).and(InvokerDocument.NAME_KEY).is(nameKey));
	}

	boolean replace(InvokerDocument replacement) {
		return documents.update(InvokerDocument.class,
				where(InvokerDocument.ID).is(replacement.id())
					.and(InvokerDocument.OWNER).is(replacement.owner())
					.and(InvokerDocument.REVISION).is(replacement.revision() - 1),
				contentChange(replacement.name(), replacement.nameKey(), replacement.revision(),
						replacement.invoker())) > 0;
	}

	boolean replaceWithAccess(String userId, String key, long revision, String name, String nameKey,
			Document parts) {
		return documents.update(InvokerDocument.class,
				new Criteria().andOperator(where(InvokerDocument.ID).is(key),
						// The revision number is not enough: a change of an ACL entry does not change it.
						access.accessCondition(userId, AccessLevel.EDIT), where(InvokerDocument.REVISION).is(revision)),
				contentChange(name, nameKey, revision + 1, parts)) > 0;
	}

	private static Update contentChange(String name, String nameKey, long revision, Document parts) {
		return new Update().set(InvokerDocument.NAME, name)
			.set(InvokerDocument.NAME_KEY, nameKey)
			.set(InvokerDocument.REVISION, revision)
			.set(InvokerDocument.INVOKER, parts);
	}

	Optional<InvokerDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(InvokerDocument.class,
				new Criteria().andOperator(where(InvokerDocument.ID).is(key), access.accessCondition(userId)));
	}

	Set<String> findExistingKeys(Collection<String> keys) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).in(keys), Sort.unsorted(),
					InvokerDocument.NAME)
			.stream()
			.map(found -> found.getString(InvokerDocument.ID))
			.collect(Collectors.toSet());
	}

	Optional<StoredAcl> findStoredAccessByKey(String key) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).is(key), Sort.unsorted(),
					StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	boolean replaceAcl(String userId, String key, List<Document> expected, List<Document> entries) {
		// An invoker without an ACL entry can have an empty list or no list.
		Criteria unchanged = expected.isEmpty()
				? new Criteria().orOperator(where(InvokerDocument.ACL).is(List.of()),
						where(InvokerDocument.ACL).is(null))
				: where(InvokerDocument.ACL).is(expected);
		return documents.update(InvokerDocument.class,
				new Criteria().andOperator(where(InvokerDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.ADMIN), unchanged),
				new Update().set(InvokerDocument.ACL, entries)) > 0;
	}

	Optional<InvokerAccessRevision> findAccessRevisionByKey(String userId, String key) {
		return documents
			.findFields(InvokerDocument.class,
					new Criteria().andOperator(where(InvokerDocument.ID).is(key), access.accessCondition(userId)),
					Sort.unsorted(), InvokerAccessRevision.fields())
			.stream()
			.findFirst()
			.map(InvokerAccessRevision::of);
	}

	Optional<InvokerAccessConfig> findAccessConfigByKey(String userId, String key) {
		return documents
			.findFields(InvokerDocument.class,
					new Criteria().andOperator(where(InvokerDocument.ID).is(key), access.accessCondition(userId)),
					Sort.unsorted(), InvokerAccessConfig.fields())
			.stream()
			.findFirst()
			.map(InvokerAccessConfig::of);
	}

	List<ConfigItem> findConfigByKey(String key) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).is(key), Sort.unsorted(),
					InvokerStorageMapping.configField())
			.stream()
			.findFirst()
			.map(InvokerStorageMapping::toConfig)
			.orElse(List.of());
	}

	void forEachItemAccess(Collection<String> keys, BiConsumer<String, List<ConfigItem>> action) {
		if (keys.isEmpty()) {
			return;
		}
		documents.forEachFields(InvokerDocument.class, where(InvokerDocument.ID).in(keys),
				found -> action.accept(found.getString(InvokerDocument.ID), InvokerStorageMapping.toConfig(found)),
				InvokerStorageMapping.itemAccessFields());
	}

	Optional<InvokerTestSource> findTestSourceByKey(String key) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.ID).is(key), Sort.unsorted(),
					InvokerTestSource.fields())
			.stream()
			.findFirst()
			.map(InvokerTestSource::of);
	}

	Optional<Invoker> findModelByKey(String key) {
		return documents.findOne(InvokerDocument.class, where(InvokerDocument.ID).is(key))
			.map(stored -> InvokerStorageMapping.toInvoker(stored.invoker()));
	}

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

	Map<String, String> findNamesWithAccess(String userId, Collection<String> keys) {
		return documents
			.findFields(InvokerDocument.class,
					new Criteria().andOperator(where(InvokerDocument.ID).in(keys), access.accessCondition(userId)),
					Sort.unsorted(), InvokerDocument.NAME)
			.stream()
			.collect(Collectors.toUnmodifiableMap(found -> found.getString(InvokerDocument.ID),
					found -> found.getString(InvokerDocument.NAME)));
	}

	List<InvokerIdentity> findListedIdentitiesOrderedByName(String userId) {
		return documents
			.findFields(InvokerDocument.class, access.listCondition(userId), BY_NAME, withSortKey(InvokerDocument.NAME))
			.stream()
			.map(InvokerIdentity::of)
			.toList();
	}

	List<InvokerSummary> findListedSummariesOrderedByName(String userId) {
		return summariesMatching(access.listCondition(userId));
	}

	List<InvokerSummary> findSummariesOrderedByName() {
		return summariesMatching(new Criteria());
	}

	/**
	 * The database shortens the texts: nothing limits them except the size of 1 invoker, and the texts of many invokers
	 * together would fill the memory of core.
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
	 * With the sort key in the projection, the database drops the large parts before the sort. Without it, the sort
	 * holds the whole documents, and large invokers fill its memory.
	 */
	private static String[] withSortKey(String... fields) {
		String[] withKey = Arrays.copyOf(fields, fields.length + 1);
		withKey[fields.length] = InvokerDocument.NAME_KEY;
		return withKey;
	}

	List<InvokerAccessIdentity> findAccessIdentitiesByKeys(String userId, Collection<String> keys) {
		return documents
			.findFields(InvokerDocument.class,
					new Criteria().andOperator(where(InvokerDocument.ID).in(keys), access.accessCondition(userId)),
					Sort.unsorted(), InvokerAccessIdentity.fields())
			.stream()
			.map(InvokerAccessIdentity::of)
			.toList();
	}

	long deleteWithAccessByKeys(String userId, Collection<String> keys) {
		return documents.delete(InvokerDocument.class, new Criteria().andOperator(where(InvokerDocument.ID).in(keys),
				access.accessCondition(userId, AccessLevel.DELETE)));
	}

	@Override
	public List<NameRevision> findNameRevisionsOfOwner(String ownerId) {
		return documents
			.findFields(InvokerDocument.class, where(InvokerDocument.OWNER).is(ownerId), BY_NAME,
					NAME_REVISION_FIELDS)
			.stream()
			.map(InvokerRepository::nameRevision)
			.toList();
	}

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

	@Override
	public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
		return documents.update(InvokerDocument.class,
				where(InvokerDocument.ID).is(key).and(InvokerDocument.OWNER).is(ownerId),
				ownerChange(newOwnerId)) > 0;
	}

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
