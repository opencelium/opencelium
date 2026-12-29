package io.opencelium.core.auth.totp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;

import org.springframework.stereotype.Component;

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

	public String issue(String tenantId, String userId) {
		byte[] bytes = new byte[RANDOM_BYTES];
		random.nextBytes(bytes);
		String totpChallenge = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		records.insert(new TotpChallengeRecord(null, tenantId, hashOf(totpChallenge), userId,
				clock.instant().plus(TotpChallengeRecord.LIFE)));
		return totpChallenge;
	}

	/** The TTL index removes a record only some time after its end. */
	Optional<TotpChallengeRecord> find(String totpChallenge) {
		return records.findByHash(hashOf(totpChallenge)).filter(found -> clock.instant().isBefore(found.expiresAt()));
	}

	boolean use(TotpChallengeRecord challenge) {
		return records.deleteByHash(challenge.challengeHash());
	}

	void endAllOfUser(String userId) {
		records.deleteAllOfUser(userId);
	}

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
