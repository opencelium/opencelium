package io.opencelium.core.auth.totp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * Makes the TOTP challenges of the local logins whose password was correct, and finds them again at the end of the
 * login. A TOTP challenge is 32 random bytes of {@link SecureRandom} in the base64url form without padding. It is a
 * random value and no key material, and the SHA-256 hash that the challenge record holds uses no key. A person who
 * reads the database thus has no TOTP challenge to give back.
 * <p>
 * A TOTP challenge lives for {@link TotpChallengeRecord#LIFE}. MongoDB removes a record only approximately each 60
 * seconds after its end, so {@link #find} compares the end with the clock of the application. A TOTP challenge has 1
 * use: of 2 calls of {@link #use} for 1 TOTP challenge, only 1 succeeds.
 */
@Component
public final class TotpChallenges {

	private static final int RANDOM_BYTES = 32;

	private final SecureRandom random = new SecureRandom();

	private final TotpChallengeRepository records;

	private final Clock clock;

	TotpChallenges(TotpChallengeRepository records, Clock clock) {
		this.records = records;
		this.clock = clock;
	}

	/**
	 * Keeps a challenge record for the user of a login whose password was correct.
	 *
	 * @param tenantId the ID of the tenant of the user, which must be the current tenant
	 * @param userId   the ID of the OpenCelium user
	 * @return the TOTP challenge for the response of the login; the challenge record holds only its hash
	 */
	public String issue(String tenantId, String userId) {
		byte[] bytes = new byte[RANDOM_BYTES];
		random.nextBytes(bytes);
		String totpChallenge = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		records.insert(new TotpChallengeRecord(null, tenantId, hashOf(totpChallenge), userId,
				clock.instant().plus(TotpChallengeRecord.LIFE)));
		return totpChallenge;
	}

	/**
	 * @param totpChallenge the TOTP challenge that the HTTP client gave
	 * @return the challenge record of the current tenant; nothing when no challenge record has the hash of the TOTP
	 *         challenge, or when the TOTP challenge reached its end
	 */
	Optional<TotpChallengeRecord> find(String totpChallenge) {
		return records.findByHash(hashOf(totpChallenge)).filter(found -> clock.instant().isBefore(found.expiresAt()));
	}

	/**
	 * Uses the TOTP challenge of the challenge record: deletes the record in 1 operation of the database.
	 *
	 * @return whether this call used it; false when another request used it first
	 */
	boolean use(TotpChallengeRecord challenge) {
		return records.deleteByHash(challenge.challengeHash());
	}

	/**
	 * Ends each open TOTP challenge of the user of the current tenant: deletes their challenge records. The login with a
	 * TOTP challenge of such a record then gets the refusal for an unknown TOTP challenge, also when its code is correct.
	 * A user without a TOTP challenge is no error.
	 *
	 * @param userId the ID of the OpenCelium user
	 */
	void endAllOfUser(String userId) {
		records.deleteAllOfUser(userId);
	}

	/** The SHA-256 hash of the UTF-8 bytes of the TOTP challenge in the base64url form without padding. */
	private static String hashOf(String totpChallenge) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(totpChallenge.getBytes(StandardCharsets.UTF_8));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Each JVM has SHA-256.", ex);
		}
	}

}
