package io.opencelium.core.workflow.store;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.bson.Document;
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
import io.opencelium.core.workflow.shared.SecondStart;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The workflows collection, limited to the workflows of the current tenant: each operation goes through the
 * tenant-document access, so a workflow of another tenant looks like a workflow that does not exist. The read of 1
 * workflow carries the access condition of the access control, so the nodes of a workflow without access for the
 * OpenCelium user never leave the database. The only exceptions are the 2 reads for the turn of a run, which serve no
 * request of an OpenCelium user.
 * <p>
 * Only the 2 reads of 1 workflow give its draft. The lists, the reads of the ACL entries, the read for a run record, the
 * read of the second starts, the reads of the move and the reads for the global variables name the few fields that they
 * need, and the 2 replaces and the delete give no document. Thus a draft of some megabytes stays in the database, and a
 * damaged draft stops none of these operations.
 * <p>
 * The reads for the global variables carry the access condition for the access level {@code view}, the one of a read of a
 * workflow, or its opposite. So they give no key and no name of a workflow that the OpenCelium user cannot read, but only
 * the number of these workflows.
 * <p>
 * The replace carries the access condition for the access level {@code edit}, and the delete the one for the access level
 * {@code delete}, so a workflow whose access changed after the examination of the caller stays as it is. The replace also
 * carries the revision number that the caller read, so of 2 changes of the same revision number only 1 matches. A move to
 * a new owner keeps the revision number, so the replace carries the owner too: the rules for a change depend on it.
 * <p>
 * The replace of the ACL entries carries the access condition for the access level {@code admin}, and it replaces the list
 * only while the stored list is still the one that the caller read. It keeps the revision number, because an ACL entry is
 * no content of the workflow.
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
	 * Reads the workflow for the turn of a run, without an examination of an access level: nobody is logged in at a turn, and
	 * the start of the run examined the sender.
	 *
	 * @param key the workflow key
	 * @return the workflow; nothing for a key that no workflow of the current tenant has
	 */
	Optional<WorkflowDocument> findByKeyWithoutAccessLevel(String key) {
		return documents.findOne(WorkflowDocument.class, where(WorkflowDocument.ID).is(key));
	}

	/**
	 * Reads only the choice for the second start of some workflows, without an examination of an access level, as
	 * {@link #findByKeyWithoutAccessLevel} does.
	 *
	 * @param keys the workflow keys
	 * @return the choice by the workflow key, without the workflows that have none or an unknown one
	 */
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

	private static Optional<SecondStart> secondStartOf(Document fields) {
		return fields.get(WorkflowDocument.SETTINGS) instanceof Document settings
				&& settings.get(StoredSettings.SECOND_START) instanceof String text ? SecondStart.of(text)
						: Optional.empty();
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

	/**
	 * Reads only the owner, the ACL entries, the name and the revision number of the workflow, with the condition of
	 * {@link #findWithAccessByKey}. The caller still examines the access level of the user on them.
	 *
	 * @param userId the ID of the OpenCelium user who starts the workflow, stops a run or reads a run record
	 * @param key    the workflow key
	 * @return the fields of the workflow for a run record; nothing for a key that no workflow of the current tenant has and
	 *         for a workflow without an access level for the user
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link WorkflowForRun#of} says
	 */
	Optional<WorkflowForRun> findForRunWithAccessByKey(String userId, String key) {
		return documents
			.findFields(WorkflowDocument.class, withAccess(userId, key), Sort.unsorted(), WorkflowForRun.fields())
			.stream()
			.findFirst()
			.map(WorkflowForRun::of);
	}

	private Criteria withAccess(String userId, String key) {
		return new Criteria().andOperator(where(WorkflowDocument.ID).is(key), access.accessCondition(userId));
	}

	/**
	 * Replaces the name, the name key, the description, the settings, the draft, the names of its global variables and the
	 * revision number of the stored workflow, in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#EDIT} on it, its stored revision number is the given one, and its owner is the owner of the changed
	 * workflow. So the nodes and the names of their global variables always agree. A description or a layout that is
	 * {@code null} is removed, as a make stores no field for it. The owner and the ACL entries stay as the database has
	 * them. The unique index of the owner refuses the name key of another workflow, so a name in use needs no read before
	 * the write.
	 *
	 * @param userId   the ID of the OpenCelium user who changes
	 * @param revision the revision number that the caller read
	 * @param changed  the workflow after the change, with the key and the owner of the stored workflow that the caller
	 *                 examined, and the next revision number
	 * @return {@code true} when this call replaced the workflow; {@code false} when no workflow of the current tenant has
	 *         the key any more, the access level of the user on it is below {@code edit}, its stored revision number is not
	 *         the given one, or it has another owner
	 * @throws org.springframework.dao.DuplicateKeyException when the workflow matches the condition and its owner has
	 *                                                       another workflow with the name key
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
	 * Deletes the workflow, only when the user has the access level {@link AccessLevel#DELETE} on it.
	 *
	 * @param userId the ID of the OpenCelium user who deletes
	 * @param key    the workflow key
	 * @return {@code true} when this call deleted the workflow; {@code false} when no workflow of the current tenant has
	 *         the key any more or the access level of the user on it is below {@code delete}
	 */
	boolean deleteWithAccessByKey(String userId, String key) {
		return documents.delete(WorkflowDocument.class, new Criteria().andOperator(where(WorkflowDocument.ID).is(key),
				access.accessCondition(userId, AccessLevel.DELETE))) > 0;
	}

	/**
	 * Reads only the owner and the ACL entries, with the condition of {@link #findWithAccessByKey}, and keeps the ACL
	 * entries as the database stores them, for {@link #replaceAcl}. The caller still examines the access level of the user
	 * on them.
	 *
	 * @param userId the ID of the OpenCelium user who uses the ACL entries
	 * @param key    the workflow key
	 * @return the owner and the ACL entries as the model and as stored; nothing for a key that no workflow of the current
	 *         tenant has and for a workflow without an access level for the user
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	Optional<StoredAcl> findStoredAclWithAccessByKey(String userId, String key) {
		return documents
			.findFields(WorkflowDocument.class, withAccess(userId, key), Sort.unsorted(), StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	/**
	 * Replaces the list of ACL entries in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#ADMIN} on the workflow and the stored list is equal to the list that the caller read, in each
	 * entry, each field and the order. So a write that changed the list in between, or an access level of the user that
	 * dropped, makes the update match nothing. The update changes no other field, also not the revision number.
	 *
	 * @param userId   the ID of the OpenCelium user who changes the list
	 * @param key      the workflow key
	 * @param expected the stored entries that the caller read; empty for a workflow with no entry, also one that has no
	 *                 stored list
	 * @param entries  the new stored entries
	 * @return {@code true} when the list is replaced; {@code false} when no workflow of the current tenant has the key, the
	 *         user has no access level {@code admin} on it, or the stored list is not the expected one
	 */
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

	/**
	 * Reads the summary of each workflow that the list condition of the user matches: the workflows that the user owns and
	 * the workflows with an ACL entry for the user or for each OpenCelium user, also for the tenant admin. The index of the
	 * owner and the index of the ACL entries serve the read.
	 *
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the matching summaries, in no fixed order; empty when none matches
	 * @throws IllegalStateException when a stored ACL entry of a matching workflow is unreadable, as
	 *                               {@link StoredAclMapping#toRule} says
	 */
	List<WorkflowSummary> findListedSummaries(String userId) {
		return summariesMatching(access.listCondition(userId));
	}

	/**
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the summary of each workflow that the access condition of the user matches, in no fixed order: for the tenant
	 *         admin, each workflow of the current tenant
	 * @throws IllegalStateException when a stored ACL entry of a matching workflow is unreadable, as
	 *                               {@link StoredAclMapping#toRule} says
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

	/**
	 * Reads only the workflow key and the workflow name of the workflows that name a global variable and that the user can
	 * read. The index of the tenant and the names of the global variables serves the read.
	 *
	 * @param userId         the ID of the OpenCelium user
	 * @param globalVariable the name of the global variable; the comparison is case-sensitive
	 * @param withoutKeys    the keys of the workflows to leave out; empty to leave out none
	 * @return each such workflow on which the user has an access level of at least {@link AccessLevel#VIEW}, in no fixed
	 *         order
	 */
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

	/**
	 * Counts the workflows that {@link #findReadableUsing} leaves out because the user cannot read them. The condition is
	 * the opposite of its access condition, so the 2 results never count 1 workflow 2 times.
	 */
	long countNotReadableUsing(String userId, String globalVariable, Collection<String> withoutKeys) {
		return documents.count(WorkflowDocument.class, new Criteria().andOperator(using(globalVariable, withoutKeys),
				new Criteria().norOperator(access.accessCondition(userId, AccessLevel.VIEW))));
	}

	private static Criteria using(String globalVariable, Collection<String> withoutKeys) {
		return where(WorkflowDocument.GLOBAL_VARIABLES).is(globalVariable).and(WorkflowDocument.ID).nin(withoutKeys);
	}

	/**
	 * Reads only the workflow keys of the list on which the user has an access level of at least {@link AccessLevel#VIEW}.
	 * The database examines the access level, so each other field stays there.
	 *
	 * @param userId the ID of the OpenCelium user
	 * @param keys   the workflow keys to look for
	 * @return the keys of the list whose workflow the user can read; empty when there is none
	 */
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
