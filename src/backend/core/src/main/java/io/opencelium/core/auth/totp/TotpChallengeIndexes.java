package io.opencelium.core.auth.totp;

import java.time.Duration;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.tenant.TenantDocument;

@Component
class TotpChallengeIndexes implements InitializingBean {

	private static final String EXPIRES_AT_TTL = "expiresAt_ttl";

	private static final String TENANT_CHALLENGE_HASH = "tenantId_challengeHash_unique";

	private final MongoTemplate mongo;

	TotpChallengeIndexes(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public void afterPropertiesSet() {
		mongo.indexOps(TotpChallengeRecord.class).createIndex(new Index()
				.on(TotpChallengeRecord.EXPIRES_AT, Sort.Direction.ASC).expire(Duration.ZERO).named(EXPIRES_AT_TTL));
		mongo.indexOps(TotpChallengeRecord.class).createIndex(new Index()
				.on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
				.on(TotpChallengeRecord.CHALLENGE_HASH, Sort.Direction.ASC).unique().named(TENANT_CHALLENGE_HASH));
	}

}
