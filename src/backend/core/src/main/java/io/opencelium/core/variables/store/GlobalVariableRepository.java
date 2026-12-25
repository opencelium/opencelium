package io.opencelium.core.variables.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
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
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.variables.shared.GlobalVariableFields;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The collection of the global variables, limited to those of the current tenant: each operation goes through the
 * tenant-document access, so a global variable of another tenant looks like one that does not exist. The read of 1
 * global variable and the read of the list of an OpenCelium user carry a condition of the access control, so the value
 * of a global variable without an access level for the OpenCelium user never leaves the database. The change and the
 * delete carry the condition with the access level that each of them needs.
 * <p>
 * The read of the global variables that a workflow names has no condition of the access control, because the check of a
 * workflow must know a secret global variable also without an access level on it, and a run has the access levels of the
 * owner of the workflow. The service examines the access level, and gives a value only to an OpenCelium user or to a run
 * that can use the global variable.
 * <p>
 * The read of the ACL entries has no condition of the access control. It gives only the owner and the ACL entries, and
 * the service examines the access level on them. The write of the ACL entries carries the condition with the access level
 * {@code admin}, and it replaces the list only while the stored list is still the one that the caller read.
 * <p>
 * The move of the global variables of a deleted OpenCelium user to a new owner and the removal of the ACL entries for
 * that OpenCelium user have no condition of the access control either: only the delete of an OpenCelium user calls them,
 * and its sender has the access level {@code admin} on each global variable of the tenant.
 */
@Repository
class GlobalVariableRepository {

	private final TenantDocuments documents;

	private final ResourceAccess access;

	GlobalVariableRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	/**
	 * @throws org.springframework.dao.DuplicateKeyException when a global variable of the tenant has the name key
	 */
	void insert(GlobalVariableDocument variable) {
		documents.insert(variable);
	}

	/**
	 * Reads the global variable only when the access condition of the user matches. The caller still examines the access
	 * level of the user on the owner and the ACL entries that this read gives.
	 *
	 * @param userId the ID of the OpenCelium user who reads
	 * @param key    the global variable key
	 * @return the global variable; nothing for a key that no global variable of the current tenant has and for a global
	 *         variable without an access level for the user
	 */
	Optional<GlobalVariableDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(GlobalVariableDocument.class, new Criteria()
			.andOperator(where(GlobalVariableDocument.ID).is(key), access.accessCondition(userId)));
	}

	/**
	 * Reads each global variable that the list condition of the user matches: the global variables that the user owns
	 * and the global variables with an ACL entry for the user or for each OpenCelium user, also for the tenant admin.
	 *
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the matching global variables of the current tenant, in no order; empty when none matches
	 */
	List<GlobalVariableDocument> findListed(String userId) {
		return documents.find(GlobalVariableDocument.class, access.listCondition(userId));
	}

	/**
	 * Reads each global variable of the current tenant, of each owner, without a condition of the access control. The
	 * caller asks the access control for the access level on each of them.
	 *
	 * @return the global variables of the current tenant, in no order; empty when the tenant has none
	 */
	List<GlobalVariableDocument> findAll() {
		return documents.find(GlobalVariableDocument.class, new Criteria());
	}

	/**
	 * Reads only a few fields of the global variables with these names, of each owner, without a condition of the access
	 * control: the caller examines the access level. The query uses the name key, so that the unique index of the names
	 * finds each global variable, and the comparison of the name itself is case-sensitive.
	 *
	 * @param names      the names to look for
	 * @param withValues {@code true} when the caller also needs the stored values
	 * @return the summary of each global variable of the current tenant with 1 of the names, in no order
	 * @throws IllegalStateException when a stored ACL entry of 1 of these global variables is unreadable
	 */
	List<GlobalVariableSummary> findSummariesByNames(Set<String> names, boolean withValues) {
		List<GlobalVariableSummary> found = new ArrayList<>();
		forEachSummaryByNames(names, withValues, found::add);
		return found;
	}

	/**
	 * Gives the summaries of {@link #findSummariesByNames} to the action, 1 at a time, because the values of all these
	 * global variables together can be too large for the memory.
	 *
	 * @param names      the names to look for; no name makes no query
	 * @param withValues {@code true} when the action also needs the stored values
	 * @param action     gets the summary of each global variable of the current tenant with 1 of the names, in no order
	 * @throws IllegalStateException when a stored ACL entry of 1 of these global variables is unreadable
	 */
	void forEachSummaryByNames(Set<String> names, boolean withValues, Consumer<GlobalVariableSummary> action) {
		if (names.isEmpty()) {
			return;
		}
		Set<String> nameKeys = names.stream().map(GlobalVariableDocument::nameKeyOf).collect(Collectors.toSet());
		documents.forEachFields(GlobalVariableDocument.class, where(GlobalVariableDocument.NAME_KEY).in(nameKeys),
				fields -> {
					if (names.contains(fields.getString(GlobalVariableDocument.NAME))) {
						action.accept(GlobalVariableSummary.of(fields));
					}
				}, GlobalVariableSummary.fields(withValues));
	}

	/**
	 * Reads only the name of the global variable, and only when the user has the access level {@link AccessLevel#DELETE} on
	 * it. The database examines the access level, so an unreadable ACL entry does not stop the delete, and the value stays
	 * in the database.
	 *
	 * @param userId the ID of the OpenCelium user who deletes
	 * @param key    the global variable key
	 * @return the name; nothing when no global variable of the current tenant has the key or the user has no access level
	 *         of at least {@code delete} on it
	 */
	Optional<String> findNameForDelete(String userId, String key) {
		return documents
			.findFields(GlobalVariableDocument.class,
					new Criteria().andOperator(where(GlobalVariableDocument.ID).is(key),
							access.accessCondition(userId, AccessLevel.DELETE)),
					Sort.unsorted(), GlobalVariableDocument.NAME)
			.stream()
			.findFirst()
			.map(fields -> fields.getString(GlobalVariableDocument.NAME));
	}

	/**
	 * Replaces the name, the name key, the value or the secret ID, the addresses, the description and the workflow limit,
	 * and adds 1 to the revision number, in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#EDIT} on the global variable and its stored revision number is the given one. A field that is
	 * {@code null} is removed, as a make stores no field for it. So the document has a value or a secret ID, and never
	 * both. The owner, the ACL entries and each other stored field stay. The unique index of the tenant refuses the name
	 * key of another global variable, so a name in use needs no read before the write.
	 *
	 * @param userId      the ID of the OpenCelium user who changes
	 * @param key         the global variable key
	 * @param revision    the revision number that the caller read; the global variable gets the next one
	 * @param fields      the fields after the change
	 * @param newSecretId the ID of the new secret, which the secret storage holds already; {@code null} for a global
	 *                    variable that is not secret, and for fields that keep the stored secret, whose secret ID stays
	 * @return the global variable as it was before the update, when it matched the condition and now has the fields;
	 *         nothing when no global variable of the current tenant has the key, the user has no access level of at least
	 *         {@code edit} on it, or its stored revision number is not the given one
	 * @throws org.springframework.dao.DuplicateKeyException when the global variable matches the condition and another
	 *                                                       global variable of the tenant has the name key
	 */
	Optional<GlobalVariableDocument> updateWithAccessByKey(String userId, String key, long revision,
			GlobalVariableFields fields, String newSecretId) {
		Update change = new Update().set(GlobalVariableDocument.NAME, fields.name())
			.set(GlobalVariableDocument.NAME_KEY, GlobalVariableDocument.nameKeyOf(fields.name()))
			.set(GlobalVariableDocument.REVISION, revision + 1);
		setOrRemove(change, GlobalVariableDocument.VALUE, fields.secret() ? null : fields.value());
		if (!fields.keepsSecret()) {
			setOrRemove(change, GlobalVariableDocument.SECRET_ID, newSecretId);
		}
		setOrRemove(change, GlobalVariableDocument.ADDRESSES, fields.addresses());
		setOrRemove(change, GlobalVariableDocument.DESCRIPTION, fields.description());
		setOrRemove(change, GlobalVariableDocument.WORKFLOWS, fields.workflows());
		return documents.findAndModify(GlobalVariableDocument.class,
				new Criteria().andOperator(where(GlobalVariableDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.EDIT),
						where(GlobalVariableDocument.REVISION).is(revision)),
				change);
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
	 * Reads and deletes the global variable in 1 operation, only when the user has the access level
	 * {@link AccessLevel#DELETE} on it. So the caller gets the secret ID that the document has at its delete, also when
	 * a change replaces the secret at the same time.
	 *
	 * @param userId the ID of the OpenCelium user who deletes
	 * @param key    the global variable key
	 * @return the deleted global variable; nothing when no global variable of the current tenant has the key or the user
	 *         has no access level of at least {@code delete} on it
	 */
	Optional<GlobalVariableDocument> deleteWithAccessByKey(String userId, String key) {
		return documents.findAndDelete(GlobalVariableDocument.class,
				new Criteria().andOperator(where(GlobalVariableDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.DELETE)));
	}

	/**
	 * Reads only the owner and the ACL entries, so that the value of the global variable stays in the database, and keeps
	 * the ACL entries as the database stores them, for {@link #replaceAcl}. The read has no condition of the access
	 * control: the caller examines the access level.
	 *
	 * @param key the global variable key
	 * @return the owner and the ACL entries as the model and as stored; nothing for a key that no global variable of the
	 *         current tenant has
	 * @throws IllegalStateException when a stored ACL entry is unreadable, as {@link StoredAclMapping#toRule} says
	 */
	Optional<StoredAcl> findStoredAccessByKey(String key) {
		return documents
			.findFields(GlobalVariableDocument.class, where(GlobalVariableDocument.ID).is(key), Sort.unsorted(),
					StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	/**
	 * Replaces the list of ACL entries in 1 conditional update: only when the user has the access level
	 * {@link AccessLevel#ADMIN} on the global variable and the stored list is equal to the list that the caller read, in
	 * each entry, each field and the order. So a write that changed the list in between, or an access level of the user
	 * that dropped, makes the update match nothing. It never changes the revision number.
	 *
	 * @param userId   the ID of the OpenCelium user who changes the list
	 * @param key      the global variable key
	 * @param expected the stored entries that the caller read; empty for a global variable with no entry, also one that
	 *                 has no stored list
	 * @param entries  the new stored entries
	 * @return {@code true} when the list is replaced; {@code false} when no global variable of the current tenant has the
	 *         key, the user has no access level {@code admin} on it, or the stored list is not the expected one
	 */
	boolean replaceAcl(String userId, String key, List<Document> expected, List<Document> entries) {
		Criteria unchanged = expected.isEmpty()
				? new Criteria().orOperator(where(StoredAclForm.ACL).is(List.of()), where(StoredAclForm.ACL).is(null))
				: where(StoredAclForm.ACL).is(expected);
		return documents.update(GlobalVariableDocument.class,
				new Criteria().andOperator(where(GlobalVariableDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.ADMIN), unchanged),
				new Update().set(StoredAclForm.ACL, entries)) > 0;
	}

	/**
	 * Gives each global variable that the old owner owns to the new owner, and removes the ACL entry for the new owner
	 * from it. Each global variable changes in 1 operation of the database, and it keeps each other field. No name can be
	 * in use, because the unique index holds the tenant and the name key, and not the owner.
	 *
	 * @param ownerId    the ID of the OpenCelium user who owns the global variables
	 * @param newOwnerId the ID of the new owner
	 */
	void moveToOwner(String ownerId, String newOwnerId) {
		documents.update(GlobalVariableDocument.class, where(StoredAclForm.OWNER).is(ownerId),
				new Update().set(StoredAclForm.OWNER, newOwnerId)
					.pull(StoredAclForm.ACL, StoredAclForm.userEntry(newOwnerId)));
	}

	/**
	 * Removes the ACL entry for the OpenCelium user from each global variable of the current tenant that has one, of each
	 * owner. The entry for each OpenCelium user and the entries of other OpenCelium users stay, and no revision number
	 * changes.
	 *
	 * @param userId the ID of the OpenCelium user
	 */
	void removeUserEntries(String userId) {
		documents.update(GlobalVariableDocument.class,
				where(StoredAclForm.ACL + "." + StoredAclForm.USER_ID).is(userId),
				new Update().pull(StoredAclForm.ACL, StoredAclForm.userEntry(userId)));
	}

}
