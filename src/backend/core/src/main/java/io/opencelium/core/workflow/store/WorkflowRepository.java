package io.opencelium.core.workflow.store;

import java.util.Optional;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The workflows collection, limited to the workflows of the current tenant: each operation goes through the
 * tenant-document access, so a workflow of another tenant looks like a workflow that does not exist. The read of 1
 * workflow carries the access condition of the access control, so the nodes of a workflow without access for the
 * OpenCelium user never leave the database.
 */
@Repository
class WorkflowRepository {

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
		return documents.findOne(WorkflowDocument.class, new Criteria()
			.andOperator(where(WorkflowDocument.ID).is(key), access.accessCondition(userId)));
	}

}
