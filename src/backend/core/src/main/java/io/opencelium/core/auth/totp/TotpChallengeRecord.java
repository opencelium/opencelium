package io.opencelium.core.auth.totp;

import java.time.Duration;
import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/** Only the hash of the TOTP challenge, so that a person who reads the database has no TOTP challenge to give back. */
@Document(TotpChallengeRecord.COLLECTION)
record TotpChallengeRecord(@Id String id, String tenantId, String challengeHash, String userId, Instant expiresAt)
		implements TenantDocument {

	static final String COLLECTION = "totp_challenges";

	static final String CHALLENGE_HASH = "challengeHash";

	static final String USER_ID = "userId";

	static final String EXPIRES_AT = "expiresAt";

	static final Duration LIFE = Duration.ofMinutes(5);

}
