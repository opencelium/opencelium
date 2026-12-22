package io.opencelium.core.variables.store;

import java.util.Optional;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The collection of the global variables, limited to those of the current tenant: each operation goes through the
 * tenant-document access, so a global variable of another tenant looks like one that does not exist. The read of 1
 * global variable carries the access condition of the access control, so the value of a global variable without an
 * access level for the OpenCelium user never leaves the database.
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

}
