package io.opencelium.core.connector.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.tenant.TenantDocument;

/**
 * Creates the indexes of the connectors collection at startup; Spring Data's automatic index creation is off. The
 * connector names of 1 owner are unique in a tenant, not case-sensitive: the first index holds the tenant, the owner
 * and the name key, so the database refuses a second connector with the name key of a connector of the owner, also
 * when 2 makes of the same name run at the same time. The second index holds the tenant and the user IDs of the ACL
 * entries and is not unique, so that the list finds the connectors with an entry for 1 OpenCelium user. The third index
 * holds the tenant and the invoker key and is not unique, so that the search for the invoker keys in use by the delete
 * of an invoker reads no other connector.
 */
@Component
class ConnectorIndexes implements InitializingBean {

	static final String TENANT_OWNER_NAME_KEY = "tenantId_owner_nameKey_unique";

	static final String TENANT_ACL_USER_ID = "tenantId_acl_userId";

	static final String TENANT_INVOKER = "tenantId_invoker";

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
	}

}
