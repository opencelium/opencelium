package io.opencelium.core.workflow.template;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.share.move.MovableResources;
import io.opencelium.core.share.move.NameRevision;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class WorkflowTemplateRepository implements MovableResources {

	private static final Sort BY_NAME_KEY = Sort.by(Sort.Order.asc(WorkflowTemplateDocument.NAME_KEY));

	private static final String[] NAME_REVISION_FIELDS = { WorkflowTemplateDocument.NAME,
			WorkflowTemplateDocument.NAME_KEY, WorkflowTemplateDocument.REVISION };

	private final TenantDocuments documents;

	private final ResourceAccess access;

	WorkflowTemplateRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	void insert(WorkflowTemplateDocument template) {
		documents.insert(template);
	}

	/// Each access level matches: the caller must examine the level that it needs.
	Optional<WorkflowTemplateDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(WorkflowTemplateDocument.class, withAccess(userId, key));
	}

	/// Without the draft, so that a damaged one does not stop a delete or a share. Each access level matches.
	Optional<StoredAcl> findStoredAclWithAccessByKey(String userId, String key) {
		return documents
			.findFields(WorkflowTemplateDocument.class, withAccess(userId, key), Sort.unsorted(),
					StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	/// Without the drafts, so that a damaged one does not stop a delete. Each access level matches.
	Map<String, AccessRule> findRulesWithAccessByKeys(String userId, Collection<String> keys) {
		return documents
			.findFields(WorkflowTemplateDocument.class,
					new Criteria().andOperator(where(WorkflowTemplateDocument.ID).in(keys),
							access.accessCondition(userId)),
					Sort.unsorted(), StoredAclMapping.fields())
			.stream()
			.collect(Collectors.toMap(fields -> fields.getString(WorkflowTemplateDocument.ID),
					StoredAclMapping::toRule));
	}

	boolean replaceWithAccess(String userId, long revision, WorkflowTemplateDocument changed) {
		Update change = new Update().set(WorkflowTemplateDocument.NAME, changed.name())
			.set(WorkflowTemplateDocument.NAME_KEY, changed.nameKey())
			.set(WorkflowTemplateDocument.REVISION, changed.revision());
		if (changed.description() == null) {
			change.unset(WorkflowTemplateDocument.DESCRIPTION);
		}
		else {
			change.set(WorkflowTemplateDocument.DESCRIPTION, changed.description());
		}
		return documents.update(WorkflowTemplateDocument.class,
				new Criteria().andOperator(where(WorkflowTemplateDocument.ID).is(changed.id()),
						access.accessCondition(userId, AccessLevel.EDIT),
						where(WorkflowTemplateDocument.REVISION).is(revision)),
				change) > 0;
	}

	long deleteWithAccessByKeys(String userId, Collection<String> keys) {
		return documents.delete(WorkflowTemplateDocument.class,
				new Criteria().andOperator(where(WorkflowTemplateDocument.ID).in(keys),
						access.accessCondition(userId, AccessLevel.DELETE)));
	}

	boolean replaceAcl(String userId, String key, List<Document> expected, List<Document> entries) {
		return documents.update(WorkflowTemplateDocument.class,
				new Criteria().andOperator(where(WorkflowTemplateDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.ADMIN),
						where(WorkflowTemplateDocument.ACL).is(expected)),
				new Update().set(WorkflowTemplateDocument.ACL, entries)) > 0;
	}

	List<TemplateSummary> findListedSummaries(String userId) {
		return summariesMatching(access.listCondition(userId));
	}

	List<TemplateSummary> findSummariesWithAccess(String userId) {
		return summariesMatching(access.accessCondition(userId));
	}

	/// Without the drafts: those of a whole list can be too large for the memory.
	private List<TemplateSummary> summariesMatching(Criteria condition) {
		return documents
			.findFields(WorkflowTemplateDocument.class, condition, Sort.unsorted(), TemplateSummary.fields())
			.stream()
			.map(TemplateSummary::of)
			.toList();
	}

	@Override
	public boolean nameKeyInUse(String ownerId, String nameKey) {
		return documents.count(WorkflowTemplateDocument.class,
				where(WorkflowTemplateDocument.OWNER).is(ownerId)
					.and(WorkflowTemplateDocument.NAME_KEY)
					.is(nameKey)) > 0;
	}

	@Override
	public List<NameRevision> findNameRevisionsOfOwner(String ownerId) {
		return documents
			.findFields(WorkflowTemplateDocument.class, where(WorkflowTemplateDocument.OWNER).is(ownerId), BY_NAME_KEY,
					NAME_REVISION_FIELDS)
			.stream()
			.map(WorkflowTemplateRepository::nameRevision)
			.toList();
	}

	@Override
	public Optional<NameRevision> findNameRevisionOfOwnerByKey(String ownerId, String key) {
		return documents
			.findFields(WorkflowTemplateDocument.class, ownedBy(ownerId, key), Sort.unsorted(), NAME_REVISION_FIELDS)
			.stream()
			.findFirst()
			.map(WorkflowTemplateRepository::nameRevision);
	}

	@Override
	public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
		return documents.update(WorkflowTemplateDocument.class, ownedBy(ownerId, key), ownerChange(newOwnerId)) > 0;
	}

	@Override
	public boolean moveToOwnerWithName(String key, String ownerId, long revision, String newOwnerId, String name,
			String nameKey) {
		return documents.update(WorkflowTemplateDocument.class,
				ownedBy(ownerId, key).and(WorkflowTemplateDocument.REVISION).is(revision),
				ownerChange(newOwnerId).set(WorkflowTemplateDocument.NAME, name)
					.set(WorkflowTemplateDocument.NAME_KEY, nameKey)
					.set(WorkflowTemplateDocument.REVISION, revision + 1)) > 0;
	}

	@Override
	public void removeUserEntries(String userId) {
		documents.update(WorkflowTemplateDocument.class,
				where(WorkflowTemplateDocument.ACL + "." + StoredAclForm.USER_ID).is(userId),
				new Update().pull(WorkflowTemplateDocument.ACL, StoredAclForm.userEntry(userId)));
	}

	private Criteria withAccess(String userId, String key) {
		return new Criteria().andOperator(where(WorkflowTemplateDocument.ID).is(key), access.accessCondition(userId));
	}

	private static Criteria ownedBy(String ownerId, String key) {
		return where(WorkflowTemplateDocument.ID).is(key).and(WorkflowTemplateDocument.OWNER).is(ownerId);
	}

	private static Update ownerChange(String newOwnerId) {
		return new Update().set(WorkflowTemplateDocument.OWNER, newOwnerId)
			.pull(WorkflowTemplateDocument.ACL, StoredAclForm.userEntry(newOwnerId));
	}

	private static NameRevision nameRevision(Document fields) {
		return new NameRevision(fields.getString(WorkflowTemplateDocument.ID),
				fields.getString(WorkflowTemplateDocument.NAME), fields.getString(WorkflowTemplateDocument.NAME_KEY),
				fields.get(WorkflowTemplateDocument.REVISION, Number.class).longValue());
	}

}
