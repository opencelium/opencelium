package io.opencelium.core.workflow.store;

import java.util.List;
import java.util.Optional;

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
import io.opencelium.core.share.move.MovableResources;
import io.opencelium.core.share.move.NameRevision;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The workflows collection, limited to the workflows of the current tenant: each operation goes through the
 * tenant-document access, so a workflow of another tenant looks like a workflow that does not exist. The read of 1
 * workflow carries the access condition of the access control, so the nodes of a workflow without access for the
 * OpenCelium user never leave the database.
 * <p>
 * Only the read of 1 workflow gives its draft. The lists, the read of the owner and the ACL entries, and the reads of
 * the move name the few fields that they need, and the delete gives no document. Thus a draft of some megabytes stays
 * in the database, and a damaged draft stops none of these operations.
 * <p>
 * The delete carries the access condition for the access level {@code admin}, so a workflow whose access changed after
 * the examination of the caller stays.
 * <p>
 * The move of the workflows of a deleted OpenCelium user to a new owner and the removal of the ACL entries for that
 * OpenCelium user have no condition of the access control: only the delete of an OpenCelium user calls them, and its
 * sender has the access level {@code admin} on each workflow of the tenant. A move reaches a workflow only while the old
 * owner still owns it, so that a workflow never moves 2 times.
 */
@Repository
class WorkflowRepository implements MovableResources {

	private static final Sort BY_NAME_KEY = Sort.by(Sort.Order.asc(WorkflowDocument.NAME_KEY));

	/** The stored fields of a {@link NameRevision} without the workflow key, which each read gives. */
	private static final String[] NAME_REVISION_FIELDS = { WorkflowDocument.NAME, WorkflowDocument.NAME_KEY,
			WorkflowDocument.REVISION };

	private final TenantDocuments documents;

	private final ResourceAccess access;

	WorkflowRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	/**
	 * @throws org.springframework.dao.DuplicateKeyException when the owner has a workflow with the name key already
	 */
	void insert(WorkflowDocument workflow) {
		documents.insert(workflow);
	}

	/**
	 * Reads the workflow only when the access condition of the user matches. The caller still examines the access level
	 * of the user on the owner and the ACL entries that this read gives.
	 *
	 * @param userId the ID of the OpenCelium user who reads
	 * @param key    the workflow key
	 * @return the workflow; nothing for a key that no workflow of the current tenant has and for a workflow without an
	 *         access level for the user
	 */
	Optional<WorkflowDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(WorkflowDocument.class, withAccess(userId, key));
	}

	/**
	 * Reads only the owner and the ACL entries of the workflow, with the condition of {@link #findWithAccessByKey}. The
	 * caller still examines the access level of the user on them.
	 *
	 * @param userId the ID of the OpenCelium user who uses the workflow
	 * @param key    the workflow key
	 * @return the owner and the ACL entries; nothing for a key that no workflow of the current tenant has and for a
	 *         workflow without an access level for the user
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	Optional<AccessRule> findAccessRuleWithAccessByKey(String userId, String key) {
		return documents
			.findFields(WorkflowDocument.class, withAccess(userId, key), Sort.unsorted(), StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAclMapping::toRule);
	}

	private Criteria withAccess(String userId, String key) {
		return new Criteria().andOperator(where(WorkflowDocument.ID).is(key), access.accessCondition(userId));
	}

	/**
	 * Deletes the workflow, only when the user has the access level {@link AccessLevel#ADMIN} on it.
	 *
	 * @param userId the ID of the OpenCelium user who deletes
	 * @param key    the workflow key
	 * @return {@code true} when this call deleted the workflow; {@code false} when no workflow of the current tenant has
	 *         the key any more or the user does not have the access level {@code admin} on it
	 */
	boolean deleteWithAccessByKey(String userId, String key) {
		return documents.delete(WorkflowDocument.class, new Criteria().andOperator(where(WorkflowDocument.ID).is(key),
				access.accessCondition(userId, AccessLevel.ADMIN))) > 0;
	}

	/**
	 * @param ownerId the ID of the OpenCelium user
	 * @return the fields of a list entry of each workflow that the OpenCelium user owns, in no fixed order; empty when
	 *         the user owns none
	 */
	List<WorkflowSummary> findSummariesOfOwner(String ownerId) {
		return summariesMatching(where(WorkflowDocument.OWNER).is(ownerId));
	}

	/**
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the fields of a list entry of each workflow that the access condition of the user matches, in no fixed
	 *         order: for the tenant admin, each workflow of the current tenant
	 */
	List<WorkflowSummary> findSummariesWithAccess(String userId) {
		return summariesMatching(access.accessCondition(userId));
	}

	private List<WorkflowSummary> summariesMatching(Criteria condition) {
		return documents.findFields(WorkflowDocument.class, condition, Sort.unsorted(), WorkflowSummary.fields())
			.stream()
			.map(WorkflowSummary::of)
			.toList();
	}

	@Override
	public boolean nameKeyInUse(String ownerId, String nameKey) {
		return documents.count(WorkflowDocument.class,
				where(WorkflowDocument.OWNER).is(ownerId).and(WorkflowDocument.NAME_KEY).is(nameKey)) > 0;
	}

	@Override
	public List<NameRevision> findNameRevisionsOfOwner(String ownerId) {
		return documents
			.findFields(WorkflowDocument.class, where(WorkflowDocument.OWNER).is(ownerId), BY_NAME_KEY,
					NAME_REVISION_FIELDS)
			.stream()
			.map(WorkflowRepository::nameRevision)
			.toList();
	}

	@Override
	public Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key) {
		return documents
			.findFields(WorkflowDocument.class, ownedBy(ownerId, key), Sort.unsorted(), NAME_REVISION_FIELDS)
			.stream()
			.findFirst()
			.map(WorkflowRepository::nameRevision);
	}

	/** The update keeps each other ACL entry and each other field of the workflow. */
	@Override
	public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
		return documents.update(WorkflowDocument.class, ownedBy(ownerId, key), ownerChange(newOwnerId)) > 0;
	}

	/** The update keeps each other ACL entry and each other field of the workflow. */
	@Override
	public boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
			String nameKey) {
		return documents.update(WorkflowDocument.class,
				ownedBy(ownerId, key).and(WorkflowDocument.REVISION).is(revision),
				ownerChange(newOwnerId).set(WorkflowDocument.NAME, name)
					.set(WorkflowDocument.NAME_KEY, nameKey)
					.set(WorkflowDocument.REVISION, revision + 1)) > 0;
	}

	@Override
	public void removeUserEntries(String userId) {
		documents.update(WorkflowDocument.class, where(WorkflowDocument.ACL + "." + StoredAclForm.USER_ID).is(userId),
				new Update().pull(WorkflowDocument.ACL, StoredAclForm.userEntry(userId)));
	}

	private static Criteria ownedBy(String ownerId, String key) {
		return where(WorkflowDocument.ID).is(key).and(WorkflowDocument.OWNER).is(ownerId);
	}

	private static Update ownerChange(String newOwnerId) {
		return new Update().set(WorkflowDocument.OWNER, newOwnerId)
			.pull(WorkflowDocument.ACL, StoredAclForm.userEntry(newOwnerId));
	}

	private static NameRevision nameRevision(Document fields) {
		return new NameRevision(fields.getString(WorkflowDocument.ID), fields.getString(WorkflowDocument.NAME),
				fields.getString(WorkflowDocument.NAME_KEY),
				fields.get(WorkflowDocument.REVISION, Number.class).longValue());
	}

}
