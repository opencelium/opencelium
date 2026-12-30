package io.opencelium.core.connector.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

@Component
class ConnectorIndexes implements InitializingBean {

	/**
	 * A make and a change of the name have no other check that the name is free, because 2 of them can run at the same
	 * time.
	 */
	static final String TENANT_OWNER_NAME_KEY = "tenantId_owner_nameKey_unique";

	static final String TENANT_ACL_USER_ID = "tenantId_acl_userId";

	static final String TENANT_INVOKER = "tenantId_invoker";

	static final String TENANT_GLOBAL_VARIABLES = "tenantId_globalVariables";

	private final MongoTemplate mongo;

	ConnectorIndexes(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public void afterPropertiesSet() {
		mongo.indexOps(ConnectorDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(ConnectorDocument.OWNER, Sort.Direction.ASC)
				.on(ConnectorDocument.NAME_KEY, Sort.Direction.ASC)
				.unique()
				.named(TENANT_OWNER_NAME_KEY));
		mongo.indexOps(ConnectorDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(ConnectorDocument.ACL + "." + StoredAclForm.USER_ID, Sort.Direction.ASC)
				.named(TENANT_ACL_USER_ID));
		mongo.indexOps(ConnectorDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(ConnectorDocument.INVOKER, Sort.Direction.ASC)
				.named(TENANT_INVOKER));
		mongo.indexOps(ConnectorDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(ConnectorDocument.GLOBAL_VARIABLES, Sort.Direction.ASC)
				.named(TENANT_GLOBAL_VARIABLES));
	}

}
