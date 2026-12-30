package io.opencelium.core.variables.store;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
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
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.variables.shared.GlobalVariableFields;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class GlobalVariableRepository {

	private final TenantDocuments documents;

	private final ResourceAccess access;

	GlobalVariableRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	void insert(GlobalVariableDocument variable) {
		documents.insert(variable);
	}

	long countOfOwner(String ownerId) {
		return documents.count(GlobalVariableDocument.class, where(StoredAclForm.OWNER).is(ownerId));
	}

	/** Each access level matches: the caller must examine the level that it needs. */
	Optional<GlobalVariableDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(GlobalVariableDocument.class, new Criteria()
			.andOperator(where(GlobalVariableDocument.ID).is(key), access.accessCondition(userId)));
	}

	void forEachListed(String userId, Consumer<GlobalVariableDocument> action) {
		documents.forEach(GlobalVariableDocument.class, access.listCondition(userId), action);
	}

	/**
	 * Without a condition of the access control: the caller must ask it for the access level on each global variable.
	 */
	void forEachOfTheTenant(Consumer<GlobalVariableDocument> action) {
		documents.forEach(GlobalVariableDocument.class, new Criteria(), action);
	}

	/** Without a condition of the access control: the caller must examine the access level. */
	void forEachSummaryByNames(Set<String> names, boolean withValues, Consumer<GlobalVariableSummary> action) {
		forEachFieldsByNames(names, fields -> action.accept(GlobalVariableSummary.of(fields)),
				GlobalVariableSummary.fields(withValues));
	}

	/** Without a condition of the access control: no response may show the result. */
	Map<String, String> findValueIdsByNames(Set<String> names) {
		Map<String, String> valueIds = new HashMap<>();
		forEachFieldsByNames(names,
				fields -> valueIds.put(fields.getString(GlobalVariableDocument.NAME),
						GlobalVariableSummary.valueIdOf(fields)),
				GlobalVariableDocument.NAME, GlobalVariableDocument.VALUE_ID);
		return valueIds;
	}

	private void forEachFieldsByNames(Set<String> names, Consumer<Document> action, String... projection) {
		if (names.isEmpty()) {
			return;
		}
		Set<String> nameKeys = names.stream().map(GlobalVariableDocument::nameKeyOf).collect(Collectors.toSet());
		documents.forEachFields(GlobalVariableDocument.class, where(GlobalVariableDocument.NAME_KEY).in(nameKeys),
				fields -> {
					// The query is not case-sensitive, but a reference is.
					if (names.contains(fields.getString(GlobalVariableDocument.NAME))) {
						action.accept(fields);
					}
				}, projection);
	}

	/** The database examines the access level, so an unreadable ACL entry does not stop the delete. */
	Optional<NameAndOwner> findForDelete(String userId, String key) {
		return documents
			.findFields(GlobalVariableDocument.class,
					new Criteria().andOperator(where(GlobalVariableDocument.ID).is(key),
							access.accessCondition(userId, AccessLevel.DELETE)),
					Sort.unsorted(), GlobalVariableDocument.NAME, StoredAclForm.OWNER)
			.stream()
			.findFirst()
			.map(fields -> new NameAndOwner(fields.getString(GlobalVariableDocument.NAME),
					fields.getString(StoredAclForm.OWNER)));
	}

	record NameAndOwner(String name, String owner) {

	}

	/**
	 * Gives the global variable that exactly this update replaced, because the service deletes the secret that it
	 * names. {@code newValueId} is {@code null} when the stored value stays.
	 */
	Optional<GlobalVariableDocument> updateWithAccessByKey(String userId, String key, long revision,
			GlobalVariableFields fields, String newSecretId, @Nullable String newValueId) {
		Update change = new Update().set(GlobalVariableDocument.NAME, fields.name())
			.set(GlobalVariableDocument.NAME_KEY, GlobalVariableDocument.nameKeyOf(fields.name()))
			.set(GlobalVariableDocument.REVISION, revision + 1);
		setOrRemove(change, GlobalVariableDocument.VALUE, fields.secret() ? null : fields.value());
		if (!fields.keepsSecret()) {
			setOrRemove(change, GlobalVariableDocument.SECRET_ID, newSecretId);
		}
		if (newValueId != null) {
			change.set(GlobalVariableDocument.VALUE_ID, newValueId);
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
	 * 1 operation, so that the caller gets the secret ID that the document has at its delete, also when a change
	 * replaces the secret at the same time.
	 */
	Optional<GlobalVariableDocument> deleteWithAccessByKey(String userId, String key) {
		return documents.findAndDelete(GlobalVariableDocument.class,
				new Criteria().andOperator(where(GlobalVariableDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.DELETE)));
	}

	/** Without a condition of the access control: the caller must examine the access level. */
	Optional<StoredAcl> findStoredAccessByKey(String key) {
		return documents
			.findFields(GlobalVariableDocument.class, where(GlobalVariableDocument.ID).is(key), Sort.unsorted(),
					StoredAclMapping.fields())
			.stream()
			.findFirst()
			.map(StoredAcl::of);
	}

	boolean replaceAcl(String userId, String key, List<Document> expected, List<Document> entries) {
		// The condition with null also matches a document without the field, which has no entry either.
		Criteria unchanged = expected.isEmpty()
				? new Criteria().orOperator(where(StoredAclForm.ACL).is(List.of()), where(StoredAclForm.ACL).is(null))
				: where(StoredAclForm.ACL).is(expected);
		return documents.update(GlobalVariableDocument.class,
				new Criteria().andOperator(where(GlobalVariableDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.ADMIN), unchanged),
				new Update().set(StoredAclForm.ACL, entries)) > 0;
	}

	/**
	 * Without a condition of the access control: only the delete of an OpenCelium user calls this, and its sender has
	 * {@code admin} on each global variable of the tenant.
	 */
	void moveToOwner(String ownerId, String newOwnerId) {
		documents.update(GlobalVariableDocument.class, where(StoredAclForm.OWNER).is(ownerId),
				new Update().set(StoredAclForm.OWNER, newOwnerId)
					.pull(StoredAclForm.ACL, StoredAclForm.userEntry(newOwnerId)));
	}

	/** Without a condition of the access control, for the same reason as {@link #moveToOwner}. */
	void removeUserEntries(String userId) {
		documents.update(GlobalVariableDocument.class,
				where(StoredAclForm.ACL + "." + StoredAclForm.USER_ID).is(userId),
				new Update().pull(StoredAclForm.ACL, StoredAclForm.userEntry(userId)));
	}

}
