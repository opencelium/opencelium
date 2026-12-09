package io.opencelium.core.invoker.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.tenant.TenantDocument;

/**
 * Creates the index of the invokers collection at startup; Spring Data's automatic index creation is off. The invoker
 * names of 1 owner are unique in a tenant, not case-sensitive: the index holds the tenant, the owner and the name key,
 * so the database refuses a second invoker with the name key of an invoker of the owner, also when 2 uploads of the
 * same name run at the same time.
 */
@Component
class InvokerIndexes implements InitializingBean {

	static final String TENANT_OWNER_NAME_KEY = "tenantId_owner_nameKey_unique";

	private final MongoTemplate mongo;

	InvokerIndexes(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public void afterPropertiesSet() {
		mongo.indexOps(InvokerDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(InvokerDocument.OWNER, Sort.Direction.ASC)
				.on(InvokerDocument.NAME_KEY, Sort.Direction.ASC)
				.unique()
				.named(TENANT_OWNER_NAME_KEY));
	}

}
