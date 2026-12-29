package io.opencelium.core.workflow.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

@Component
class WorkflowIndexes implements InitializingBean {

	/**
	 * A make and a change have no other check that the name is free, because 2 of them can run at the same time. It
	 * must stay the only unique index: each refused write counts as a name in use.
	 */
	static final String TENANT_OWNER_NAME_KEY = "tenantId_owner_nameKey_unique";

	static final String TENANT_GLOBAL_VARIABLES = "tenantId_globalVariables";

	/**
	 * An ACL entry for everyone has no user ID: without the kind in the index, the search for these entries would read
	 * each workflow of the tenant.
	 */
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
