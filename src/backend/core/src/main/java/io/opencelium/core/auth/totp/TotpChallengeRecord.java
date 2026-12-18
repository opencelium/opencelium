package io.opencelium.core.auth.totp;

import java.time.Duration;
import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;

/**
 * The state of 1 local login whose password was correct and whose TOTP code has not come yet, a tenant document of the
 * tenant of the login. It holds the hash of the TOTP challenge that the response of the login gave, never the TOTP
 * challenge itself. MongoDB removes a record after its end ({@link TotpChallengeIndexes}).
 *
 * @param id            the ID that the database gives the record
 * @param challengeHash the hash of the TOTP challenge
 * @param userId        the ID of the OpenCelium user whose password was correct
 * @param expiresAt     the end of the TOTP challenge: {@link #LIFE} after the password
 */
@Document(TotpChallengeRecord.COLLECTION)
record TotpChallengeRecord(@Id String id, String tenantId, String challengeHash, String userId, Instant expiresAt)
		implements TenantDocument {

	static final String COLLECTION = "totp_challenges";

	static final String CHALLENGE_HASH = "challengeHash";

	static final String USER_ID = "userId";

	static final String EXPIRES_AT = "expiresAt";

	/** The time from the correct password to the end of the TOTP challenge; a fixed value of the code. */
	static final Duration LIFE = Duration.ofMinutes(5);

}
