package io.opencelium.core.workflow.store;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.StoredAclForm;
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
 * Only the read of 1 workflow gives its draft. The lists, the read of the access and the revision number, and the reads
 * of the move name the few fields that they need, and the replace and the delete give no document. Thus a draft of some
 * megabytes stays in the database, and a damaged draft stops none of these operations.
 * <p>
 * The replace and the delete carry the access condition for the access level {@code admin}, so a workflow whose access
 * changed after the examination of the caller stays as it is. The replace also carries the revision number that the
 * caller read, so of 2 changes of the same revision number only 1 matches.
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
	 * Reads only the owner, the ACL entries and the revision number of the workflow, with the condition of
	 * {@link #findWithAccessByKey}. The caller still examines the access level of the user on them.
	 *
	 * @param userId the ID of the OpenCelium user who uses the workflow
	 * @param key    the workflow key
	 * @return the owner, the ACL entries and the revision number; nothing for a key that no workflow of the current
	 *         tenant has and for a workflow without an access level for the user
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link WorkflowAccessRevision#of} says
	 */
	Optional<WorkflowAccessRevision> findAccessRevisionWithAccessByKey(String userId, String key) {
		return documents
			.findFields(WorkflowDocument.class, withAccess(userId, key), Sort.unsorted(),
					WorkflowAccessRevision.fields())
			.stream()
			.findFirst()
			.map(WorkflowAccessRevision::of);
	}

	private Criteria withAccess(String userId, String key) {
		return new Criteria().andOperator(where(WorkflowDocument.ID).is(key), access.accessCondition(userId));
	}

	/**
	 * Replaces the name, the name key, the description, the draft and the revision number of the stored workflow, in 1
	 * conditional update: only when the user has the access level {@link AccessLevel#ADMIN} on it and its stored revision
	 * number is the given one. A description or a layout that is {@code null} is removed, as a make stores no field for
	 * it. The owner and the ACL entries stay as the database has them. The unique index of the owner refuses the name key
	 * of another workflow, so a name in use needs no read before the write.
	 *
	 * @param userId   the ID of the OpenCelium user who changes
	 * @param revision the revision number that the caller read
	 * @param changed  the workflow after the change, with the key of the stored workflow and the next revision number
	 * @return {@code true} when this call replaced the workflow; {@code false} when no workflow of the current tenant has
	 *         the key any more, the user does not have the access level {@code admin} on it, or its stored revision number
	 *         is not the given one
	 * @throws org.springframework.dao.DuplicateKeyException when the workflow matches the condition and its owner has
	 *                                                       another workflow with the name key
	 */
	boolean replaceWithAccess(String userId, long revision, WorkflowDocument changed) {
		Update change = new Update().set(WorkflowDocument.NAME, changed.name())
			.set(WorkflowDocument.NAME_KEY, changed.nameKey())
			.set(WorkflowDocument.NODES, asPlainMap(changed.nodes()))
			.set(WorkflowDocument.ORDER, changed.order())
			.set(WorkflowDocument.REVISION, changed.revision());
		setOrRemove(change, WorkflowDocument.DESCRIPTION, changed.description());
		setOrRemove(change, WorkflowDocument.LAYOUT, asPlainMap(changed.layout()));
		return documents.update(WorkflowDocument.class,
				new Criteria().andOperator(where(WorkflowDocument.ID).is(changed.id()),
						access.accessCondition(userId, AccessLevel.ADMIN), where(WorkflowDocument.REVISION).is(revision)),
				change) > 0;
	}

	/**
	 * Gives a part of a draft to an update in a form that Spring Data does not change. Spring Data maps a
	 * {@link Document} in an update key by key, without the converter of the field: it changes a text with 24
	 * hexadecimal digits at a key {@code _id} into an ID of the database, and no read accepts that value in a draft. It
	 * gives each other map to {@link UnchangedForm}, as at an insert.
	 */
	private static Map<String, Object> asPlainMap(Document part) {
		return part == null ? null : new LinkedHashMap<>(part);
	}

	private static void setOrRemove(Update change, String field, Object value) {
		if (value == null) {
			change.unset(field);
		}
		else {
			change.set(field, value);
		}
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
