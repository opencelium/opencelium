package io.opencelium.core.variables.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * Creates the indexes of the collection of the global variables at startup; Spring Data's automatic index creation is
 * off. The names are unique in a tenant, not case-sensitive: the first index holds the tenant and the name key, so the
 * database refuses a second global variable with the name of another one, also when 2 makes or changes to the same name
 * run at the same time. The second index holds the tenant and the owner and is not unique, so that each make can count
 * the global variables of its owner without a read of their values.
 */
@Component
class GlobalVariableIndexes implements InitializingBean {

	static final String TENANT_NAME_KEY = "tenantId_nameKey_unique";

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
