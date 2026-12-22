package io.opencelium.core.variables.store;

import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The collection of the global variables, limited to those of the current tenant: each operation goes through the
 * tenant-document access, so a global variable of another tenant looks like one that does not exist. The read of 1
 * global variable and the read of the list of an OpenCelium user carry a condition of the access control, so the value
 * of a global variable without an access level for the OpenCelium user never leaves the database. The delete carries
 * the condition with the access level that it needs.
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
	 * Deletes the global variable in 1 operation, only when the user has the access level {@link AccessLevel#DELETE} on
	 * it.
	 *
	 * @param userId the ID of the OpenCelium user who deletes
	 * @param key    the global variable key
	 * @return {@code true} when the global variable is deleted; {@code false} when no global variable of the current
	 *         tenant has the key or the user has no access level of at least {@code delete} on it
	 */
	boolean deleteWithAccessByKey(String userId, String key) {
		return documents.delete(GlobalVariableDocument.class,
				new Criteria().andOperator(where(GlobalVariableDocument.ID).is(key),
						access.accessCondition(userId, AccessLevel.DELETE))) > 0;
	}

}
