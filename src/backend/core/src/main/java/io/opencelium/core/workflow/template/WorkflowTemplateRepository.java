package io.opencelium.core.workflow.template;

import java.util.Optional;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Repository
class WorkflowTemplateRepository {

	private final TenantDocuments documents;

	private final ResourceAccess access;

	WorkflowTemplateRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	void insert(WorkflowTemplateDocument template) {
		documents.insert(template);
	}

	Optional<WorkflowTemplateDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(WorkflowTemplateDocument.class, new Criteria()
			.andOperator(where(WorkflowTemplateDocument.ID).is(key), access.accessCondition(userId)));
	}

}
