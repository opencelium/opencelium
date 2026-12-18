package io.opencelium.core.user.store;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.user.TotpBlock;
import io.opencelium.core.user.UserTotpService;

/**
 * The {@link UserTotpService} of the user documents: each change is 1 conditional update of the user document.
 */
@Service
class StoredUserTotpService implements UserTotpService {

	/**
	 * How often {@link #takeTotpAttempt} reads the user again when another request changed the TOTP block after the
	 * read. Other requests change the block at most 11 times before it starts: 10 attempts up to the largest limit, then
	 * the start. Thus the twelfth try reads the block.
	 */
	private static final int ATTEMPT_TRIES = 12;

	private final UserRepository users;

	private final Clock clock;

	StoredUserTotpService(UserRepository users, Clock clock) {
		this.users = users;
		this.clock = clock;
	}

	@Override
	public boolean holdsTotpSecret(String userId, SecretReference secret) {
		return users.findById(userId)
			.map(user -> user.totp() != null && secret.equals(user.totp().secret()))
			.orElse(false);
	}

	@Override
	public boolean startTotpSetup(String userId, SecretReference replaced, SecretReference secret) {
		return users.startTotpSetupIfUnchanged(userId, replaced, secret) == 1;
	}

	@Override
	public boolean turnOnTotp(String userId, SecretReference setupSecret, List<SecretReference> recoveryCodes,
			long timeStep) {
		return users.turnOnTotpIfSetupUnchanged(userId, setupSecret, recoveryCodes, timeStep) == 1;
	}

	@Override
	public boolean useTotpTimeStep(String userId, SecretReference comparedSecret, long timeStep) {
		return users.useTotpTimeStepIfLater(userId, comparedSecret, timeStep, clock.instant()) == 1;
	}

	@Override
	public boolean useRecoveryCode(String userId, SecretReference recoveryCode) {
		return users.useRecoveryCodeIfUnused(userId, recoveryCode, clock.instant()) == 1;
	}

	@Override
	public boolean turnOffTotpWithTimeStep(String userId, SecretReference comparedSecret, long timeStep) {
		return users.unsetTotpIfTimeStepLater(userId, comparedSecret, timeStep, clock.instant()) == 1;
	}

	@Override
	public boolean turnOffTotpWithRecoveryCode(String userId, SecretReference comparedSecret,
			SecretReference recoveryCode) {
		return users.unsetTotpIfRecoveryCodeUnused(userId, comparedSecret, recoveryCode, clock.instant()) == 1;
	}

	@Override
	public Optional<TotpBlock> takeTotpAttempt(String userId, int limit) {
		for (int attempt = 0; attempt < ATTEMPT_TRIES; attempt++) {
			UserDocument user = users.findById(userId)
				.filter(UserDocument::isTotpOn)
				.orElseThrow(() -> new NoSuchElementException("No user with TOTP on and the id " + userId + "."));
			Instant now = clock.instant();
			TotpBlock read = user.totp().block();
			if (read.isBlockedAt(now)) {
				return Optional.empty();
			}
			TotpBlock taken = read.afterAttempt(limit, now);
			if (users.replaceTotpBlockIfUnchanged(userId, read, taken) == 1) {
				return taken.isBlockedAt(now) ? Optional.empty() : Optional.of(taken);
			}
		}
		throw new IllegalStateException("The user " + userId + " got no attempt after " + ATTEMPT_TRIES
				+ " tries: the TOTP block of the user changed on each try.");
	}

	@Override
	public boolean endTotpAttemptWithWrongCode(String userId, TotpBlock attempt, int limit) {
		Instant now = clock.instant();
		TotpBlock ended = attempt.afterWrongCode(limit, now);
		if (!ended.isBlockedAt(now)) {
			return false;
		}
		users.replaceTotpBlock(userId, ended);
		return true;
	}

	@Override
	public boolean resetWrongTotpCodes(String userId) {
		return users.resetWrongCodesIfNoBlock(userId, clock.instant()) == 1;
	}

}
