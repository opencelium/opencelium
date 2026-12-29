package io.opencelium.core.auth.oidc;

import java.time.Duration;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.tenant.TenantDocument;

@Component
class OidcLoginIndexes implements InitializingBean {

	private static final String EXPIRES_AT_TTL = "expiresAt_ttl";

	private static final String TENANT_STATE = "tenantId_state_unique";

	private final MongoTemplate mongo;

	OidcLoginIndexes(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public void afterPropertiesSet() {
		mongo.indexOps(OidcLoginRecord.class).createIndex(new Index().on(OidcLoginRecord.EXPIRES_AT,
				Sort.Direction.ASC).expire(Duration.ZERO).named(EXPIRES_AT_TTL));
		mongo.indexOps(OidcLoginRecord.class).createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(OidcLoginRecord.STATE, Sort.Direction.ASC).unique().named(TENANT_STATE));
	}

}
