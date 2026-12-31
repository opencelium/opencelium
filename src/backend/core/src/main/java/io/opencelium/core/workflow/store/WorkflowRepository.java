package io.opencelium.core.workflow.store;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.share.StoredAcl;
import io.opencelium.core.share.move.MovableResources;
import io.opencelium.core.share.move.NameRevision;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.variables.use.UsingWorkflow;
import io.opencelium.core.workflow.WorkflowRevision;
import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.UnchangedForm;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class WorkflowRepository implements MovableResources {

	private static final Sort BY_NAME_KEY = Sort.by(Sort.Order.asc(WorkflowDocument.NAME_KEY));

	private static final String[] NAME_REVISION_FIELDS = { WorkflowDocument.NAME, WorkflowDocument.NAME_KEY,
			WorkflowDocument.REVISION };

	private final TenantDocuments documents;

	private final ResourceAccess access;

	WorkflowRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	void insert(WorkflowDocument workflow) {
		documents.insert(workflow);
	}

	Optional<WorkflowDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(WorkflowDocument.class, withAccess(userId, key));
	}

	Optional<WorkflowDocument> findByKeyWithoutAccessLevel(String key) {
		return documents.findOne(WorkflowDocument.class, where(WorkflowDocument.ID).is(key));
	}

	/** Without an access condition: only for the start and the turn of a run, as {@code WorkflowsForRuns} says. */
	Map<String, SecondStart> findSecondStarts(Collection<String> keys) {
		if (keys.isEmpty()) {
			return Map.of();
		}
		Map<String, SecondStart> choices = new HashMap<>();
		documents
			.findFields(WorkflowDocument.class, where(WorkflowDocument.ID).in(keys), Sort.unsorted(),
					WorkflowDocument.SETTINGS + "." + StoredSettings.SECOND_START)
			.forEach(fields -> secondStartOf(fields)
				.ifPresent(choice -> choices.put(fields.getString(WorkflowDocument.ID), choice)));
		return choices;
	}

	/**
	 * No exception for an unknown choice: it would stop each waiting run of the tenant. The turn of the run then gives
	 * the error.
	 */
	private static Optional<SecondStart> secondStartOf(Document fields) {
		return fields.get(WorkflowDocument.SETTINGS) instanceof Document settings
				&& settings.get(StoredSettings.SECOND_START) instanceof String text ? SecondStart.of(text)
						: Optional.empty();
	}

	Optional<WorkflowAccessRevision> findAccessRevisionWithAccessByKey(String userId, String key) {
		return documents
			.findFields(WorkflowDocument.class, withAccess(userId, key), Sort.unsorted(),
					WorkflowAccessRevision.fields())
			.stream()
			.findFirst()
			.map(WorkflowAccessRevision::of);
	}

	Optional<WorkflowForRun> findForRunWithAccessByKey(String userId, String key) {
		return findForRun(withAccess(userId, key));
	}

	/** Without an access condition: only for a start by a trigger, as {@code WorkflowsForRuns} says. */
	Optional<WorkflowRevision> findRevisionWithoutAccessLevel(String key) {
		return findForRun(where(WorkflowDocument.ID).is(key)).map(WorkflowForRun::workflow);
	}

	private Optional<WorkflowForRun> findForRun(Criteria condition) {
		return documents
			.findFields(WorkflowDocument.class, condition, Sort.unsorted(), WorkflowForRun.fields())
			.stream()
			.findFirst()
			.map(WorkflowForRun::of);
	}

	Optional<WorkflowTriggerFacts> findTriggerFactsWithAccessByKey(String userId, String key) {
		return triggerFactsMatching(withAccess(userId, key)).stream().findFirst();
	}

	List<WorkflowTriggerFacts> findTriggerFactsWithAccessByKeys(String userId, Collection<String> keys) {
		return triggerFactsMatching(
				new Criteria().andOperator(where(WorkflowDocument.ID).in(keys), access.accessCondition(userId)));
	}

	/** Without an access condition: only for the timer of the schedules. Null is for a workflow without a choice. */
	Map<String, @Nullable String> findTimeZoneChoices(Collection<String> keys) {
		Map<String, @Nullable String> choices = new HashMap<>();
		documents
			.findFields(WorkflowDocument.class, where(WorkflowDocument.ID).in(keys), Sort.unsorted(),
					WorkflowDocument.SETTINGS + "." + StoredSettings.TIME_ZONE)
			.forEach(fields -> choices.put(fields.getString(WorkflowDocument.ID), timeZoneOf(fields)));
		return choices;
	}

	/** No exception for a damaged choice: it would stop the schedules of all workflows of the tenant. */
	private static @Nullable String timeZoneOf(Document fields) {
		return fields.get(WorkflowDocument.SETTINGS) instanceof Document settings
				? Objects.toString(settings.get(StoredSettings.TIME_ZONE), null) : null;
	}

	List<WorkflowTriggerFacts> findListedTriggerFacts(String userId) {
		return triggerFactsMatching(access.listCondition(userId));
	}

	List<WorkflowTriggerFacts> findTriggerFactsWithAccess(String userId) {
		return triggerFactsMatching(access.accessCondition(userId));
	}

	private List<WorkflowTriggerFacts> triggerFactsMatching(Criteria condition) {
		return documents.findFields(WorkflowDocument.class, condition, Sort.unsorted(), WorkflowTriggerFacts.fields())
			.stream()
			.map(WorkflowTriggerFacts::of)
			.toList();
	}

	/** Each access level matches, also {@code view}: the caller must examine the level that it needs. */
	private Criteria withAccess(String userId, String key) {
		return new Criteria().andOperator(where(WorkflowDocument.ID).is(key), access.accessCondition(userId));
	}

	/**
	 * The revision number is not enough in the condition: a move to a new owner can keep it, and the rules for a change
	 * depend on the owner. A share keeps it too, so the update must not write the ACL entries: they can be old.
	 */
	boolean replaceWithAccess(String userId, long revision, WorkflowDocument changed) {
		Update change = new Update().set(WorkflowDocument.NAME, changed.name())
			.set(WorkflowDocument.NAME_KEY, changed.nameKey())
			.set(WorkflowDocument.SETTINGS, changed.settings())
			.set(WorkflowDocument.NODES, asPlainMap(changed.nodes()))
			.set(WorkflowDocument.ORDER, changed.order())
			.set(WorkflowDocument.GLOBAL_VARIABLES, changed.globalVariables())
			.set(WorkflowDocument.REVISION, changed.revision());
		setOrRemove(change, WorkflowDocument.DESCRIPTION, changed.description());
		setOrRemove(change, WorkflowDocument.LAYOUT, asPlainMap(changed.layout()));
		return documents.update(WorkflowDocument.class,
				new Criteria().andOperator(where(WorkflowDocument.ID).is(changed.id()),
						access.accessCondition(userId, AccessLevel.EDIT), where(WorkflowDocument.OWNER).is(changed.owner()),
						where(WorkflowDocument.REVISION).is(revision)),
				change) > 0;
	}

	/**
	 * Not the {@link Document} itself: Spring Data maps it in an update without the converter {@link UnchangedForm}.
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

	boolean deleteWithAccessByKey(String userId, String key) {
		return documents.delete(WorkflowDocument.class, new Criteria().andOperator(where(WorkflowDocument.ID).is(key),
				access.accessCondition(userId, AccessLevel.DELETE))) > 0;
	}

	Optional<StoredAcl> findStoredAclWithAccessByKey(String userId, String key) {
		return documents
			.findFields(WorkflowDocument.class, withAccess(userId, key), Sort.unsorted(), StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	boolean replaceAcl(String userId, String key, List<Document> expected, List<Document> entries) {
		Criteria unchanged = expected.isEmpty()
				? new Criteria().orOperator(where(WorkflowDocument.ACL).is(List.of()),
						where(WorkflowDocument.ACL).is(null))
				: where(WorkflowDocument.ACL).is(expected);
		return documents.update(WorkflowDocument.class,
				new Criteria().andOperator(where(WorkflowDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.ADMIN), unchanged),
				new Update().set(WorkflowDocument.ACL, entries)) > 0;
	}

	List<WorkflowSummary> findListedSummaries(String userId) {
		return summariesMatching(access.listCondition(userId));
	}

	List<WorkflowSummary> findSummariesWithAccess(String userId) {
		return summariesMatching(access.accessCondition(userId));
	}

	/**
	 * Without the drafts: those of a whole list can be too large for the memory, and a damaged one must not stop the
	 * list.
	 */
	private List<WorkflowSummary> summariesMatching(Criteria condition) {
		return documents.findFields(WorkflowDocument.class, condition, Sort.unsorted(), WorkflowSummary.fields())
			.stream()
			.map(WorkflowSummary::of)
			.toList();
	}

	List<UsingWorkflow> findReadableUsing(String userId, String globalVariable, Collection<String> withoutKeys) {
		return documents
			.findFields(WorkflowDocument.class,
					new Criteria().andOperator(using(globalVariable, withoutKeys),
							access.accessCondition(userId, AccessLevel.VIEW)),
					Sort.unsorted(), WorkflowDocument.NAME)
			.stream()
			.map(fields -> new UsingWorkflow(fields.getString(WorkflowDocument.ID),
					fields.getString(WorkflowDocument.NAME)))
			.toList();
	}

	long countNotReadableUsing(String userId, String globalVariable, Collection<String> withoutKeys) {
		return documents.count(WorkflowDocument.class, new Criteria().andOperator(using(globalVariable, withoutKeys),
				new Criteria().norOperator(access.accessCondition(userId, AccessLevel.VIEW))));
	}

	private static Criteria using(String globalVariable, Collection<String> withoutKeys) {
		return where(WorkflowDocument.GLOBAL_VARIABLES).is(globalVariable).and(WorkflowDocument.ID).nin(withoutKeys);
	}

	Set<String> findReadableKeysIn(String userId, Collection<String> keys) {
		if (keys.isEmpty()) {
			return Set.of();
		}
		return documents
			.findFields(WorkflowDocument.class,
					new Criteria().andOperator(where(WorkflowDocument.ID).in(keys),
							access.accessCondition(userId, AccessLevel.VIEW)),
					Sort.unsorted(), WorkflowDocument.ID)
			.stream()
			.map(fields -> fields.getString(WorkflowDocument.ID))
			.collect(Collectors.toUnmodifiableSet());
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

	@Override
	public boolean moveToOwner(String key, String ownerId, String newOwnerId) {
		return documents.update(WorkflowDocument.class, ownedBy(ownerId, key), ownerChange(newOwnerId)) > 0;
	}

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
