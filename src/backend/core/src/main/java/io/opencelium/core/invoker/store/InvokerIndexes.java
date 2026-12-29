package io.opencelium.core.invoker.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * Only for the default database: a tenant with a database of its own needs these indexes as annotations of
 * {@link InvokerDocument}.
 */
@Component
class InvokerIndexes implements InitializingBean {

	/**
	 * Must stay the only unique index: an upload takes each refused insert as a name in use and tries the next number,
	 * without a limit.
	 */
	static final String TENANT_OWNER_NAME_KEY = "tenantId_owner_nameKey_unique";

	static final String TENANT_ACL_USER_ID = "tenantId_acl_userId";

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
		mongo.indexOps(InvokerDocument.class)
			.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(InvokerDocument.ACL + "." + StoredAclForm.USER_ID, Sort.Direction.ASC)
				.named(TENANT_ACL_USER_ID));
	}

}
