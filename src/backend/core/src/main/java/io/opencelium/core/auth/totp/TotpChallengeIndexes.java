package io.opencelium.core.auth.totp;

import java.time.Duration;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import io.opencelium.core.tenant.TenantDocument;

/**
 * Creates the indexes of the challenge records at startup; Spring Data's automatic index creation is off. A TTL index
 * on the end of a TOTP challenge removes the record of a local login that the person does not complete. MongoDB runs
 * the removal approximately each 60 seconds, so a record can stay up to about 1 minute after its end; core refuses a
 * TOTP challenge after its end by itself. A unique index on the tenant and the hash of the TOTP challenge finds the
 * record that the end of a login names without a scan of the collection, and no 2 challenge records have 1 hash.
 */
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
