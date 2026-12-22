package io.opencelium.core.variables.store;

import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.variables.shared.GlobalVariableFields;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The collection of the global variables, limited to those of the current tenant: each operation goes through the
 * tenant-document access, so a global variable of another tenant looks like one that does not exist. The read of 1
 * global variable and the read of the list of an OpenCelium user carry a condition of the access control, so the value
 * of a global variable without an access level for the OpenCelium user never leaves the database. The change and the
 * delete carry the condition with the access level that each of them needs.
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
	 * Replaces the name, the name key, the value or the secret ID, the addresses and the description, and adds 1 to the
	 * revision number, in 1 conditional update: only when the user has the access level {@link AccessLevel#EDIT} on the
	 * global variable and its stored revision number is the given one. A field that is {@code null} is removed, as a make
	 * stores no field for it. So the document has a value or a secret ID, and never both. The owner, the ACL entries and
	 * each other stored field stay. The unique index of the tenant refuses the name key of another global variable, so a
	 * name in use needs no read before the write.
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

}
