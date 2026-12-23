package io.opencelium.core.workflow.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * Creates the indexes of the workflows collection at startup; Spring Data's automatic index creation is off. The workflow
 * names of 1 owner are unique in a tenant, not case-sensitive: the first index holds the tenant, the owner and the name
 * key, so the database refuses a second workflow with the name of a workflow of the owner, also when 2 makes of the same
 * name run at the same time. The second index holds the tenant and the names of the global variables that the nodes name,
 * and it is not unique, so that the search for the workflows that use a global variable reads no other workflow. The
 * third index holds the tenant, and the subject kind and the user ID of the ACL entries, and it is not unique, so that the
 * list finds the workflows that are shared with an OpenCelium user. An ACL entry for each OpenCelium user has no user ID:
 * without the subject kind in the index, the search for these entries would read each workflow of the tenant.
 */
@Component
class WorkflowIndexes implements InitializingBean {

	static final String TENANT_OWNER_NAME_KEY = "tenantId_owner_nameKey_unique";

	static final String TENANT_GLOBAL_VARIABLES = "tenantId_globalVariables";

	static final String TENANT_ACL_KIND_USER_ID = "tenantId_acl_kind_userId";

	private final MongoTemplate mongo;

	WorkflowIndexes(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public void afterPropertiesSet() {
		mongo.indexOps(WorkflowDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(WorkflowDocument.OWNER, Sort.Direction.ASC)
				.on(WorkflowDocument.NAME_KEY, Sort.Direction.ASC)
				.unique()
				.named(TENANT_OWNER_NAME_KEY));
		mongo.indexOps(WorkflowDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(WorkflowDocument.GLOBAL_VARIABLES, Sort.Direction.ASC)
				.named(TENANT_GLOBAL_VARIABLES));
		mongo.indexOps(WorkflowDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(WorkflowDocument.ACL + "." + StoredAclForm.KIND, Sort.Direction.ASC)
				.on(WorkflowDocument.ACL + "." + StoredAclForm.USER_ID, Sort.Direction.ASC)
				.named(TENANT_ACL_KIND_USER_ID));
	}

}
