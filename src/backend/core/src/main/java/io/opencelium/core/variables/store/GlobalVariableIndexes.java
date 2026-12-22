package io.opencelium.core.variables.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.tenant.TenantDocument;

/**
 * Creates the index of the collection of the global variables at startup; Spring Data's automatic index creation is
 * off. The names are unique in a tenant, not case-sensitive: the index holds the tenant and the name key, so the
 * database refuses a second global variable with the name of another one, also when 2 makes or changes to the same name
 * run at the same time.
 */
@Component
class GlobalVariableIndexes implements InitializingBean {

	static final String TENANT_NAME_KEY = "tenantId_nameKey_unique";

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
	}

}
