package io.opencelium.core.variables.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

@Component
class GlobalVariableIndexes implements InitializingBean {

	/** Unique in the tenant, not for each owner: a workflow knows only the name, so a second one could replace it. */
	static final String TENANT_NAME_KEY = "tenantId_nameKey_unique";

	/** With this index, each make can count the global variables of its owner without a read of their values. */
	static final String TENANT_OWNER = "tenantId_owner";

	private final MongoTemplate mongo;

	GlobalVariableIndexes(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public void afterPropertiesSet() {
		mongo.indexOps(GlobalVariableDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(GlobalVariableDocument.NAME_KEY, Sort.Direction.ASC)
				.unique()
				.named(TENANT_NAME_KEY));
		mongo.indexOps(GlobalVariableDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(StoredAclForm.OWNER, Sort.Direction.ASC)
				.named(TENANT_OWNER));
	}

}
