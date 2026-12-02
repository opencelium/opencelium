package io.opencelium.core.user;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * Changes the TOTP state of a user of the current tenant: the setup, the use of a code and the TOTP block. Each change
 * is 1 conditional update of the user document. Each operation stops with {@link NoCurrentTenantException} without a
 * current tenant.
 */
@Service
public class UserTotpService {

	/**
	 * How often {@link #takeTotpAttempt} reads the user again when another request changed the TOTP block after the
	 * read. Other requests change the block at most 11 times before it starts: 10 attempts up to the largest limit, then
	 * the start. Thus the twelfth try reads the block.
	 */
	private static final int ATTEMPT_TRIES = 12;

	private final UserRepository users;

	private final Clock clock;

	UserTotpService(UserRepository users, Clock clock) {
		this.users = users;
		this.clock = clock;
	}

	/**
	 * Whether the user of the current tenant still holds the TOTP secret with this secret reference, in a setup or with
	 * TOTP on. A caller whose read of that secret failed asks it, to tell a TOTP secret that another request deleted
	 * after the caller read the user from another cause of the failure.
	 */
	public boolean holdsTotpSecret(String userId, SecretReference secret) {
		return users.findById(userId)
			.map(user -> user.totp() != null && secret.equals(user.totp().secret()))
			.orElse(false);
	}

	/**
	 * Starts a TOTP setup of a local user of the current tenant: the user document holds the secret reference of the new
	 * TOTP secret in an unconfirmed TOTP setup. The change is 1 conditional update. It does nothing for a user that is
	 * not a local user, and for a user whose TOTP data is not the data that the caller read, for example because a
	 * second setup of the same user ran at the same time. The caller deletes the replaced secret after a change, and
	 * the new secret after no change.
	 *
	 * @param userId   the ID of the user
	 * @param replaced the secret reference of the unconfirmed setup that the caller read, or {@code null} when the user
	 *                 had no TOTP data
	 * @param secret   the secret reference of the new TOTP secret
	 * @return whether the user document holds the new secret reference
	 */
	public boolean startTotpSetup(String userId, SecretReference replaced, SecretReference secret) {
		return users.startTotpSetupIfUnchanged(userId, replaced, secret) == 1;
	}

	/**
	 * Turns on TOTP for a user of the current tenant whose TOTP setup is unconfirmed: the user document holds the secret
	 * references of the recovery codes and the time step of the accepted TOTP code, and the state is on. The change is 1
	 * conditional update. It does nothing for a user without an unconfirmed setup, and for a user whose setup has
	 * another TOTP secret than the one that the caller read, for example because a second setup or a second
	 * confirmation of the same user ran at the same time. The caller deletes the secrets of the recovery codes after no
	 * change.
	 *
	 * @param userId        the ID of the user
	 * @param setupSecret   the secret reference of the TOTP secret that the caller compared the TOTP code with
	 * @param recoveryCodes the secret references of the new recovery codes
	 * @param timeStep      the time step of the accepted TOTP code
	 * @return whether the user document holds the recovery codes and has TOTP on
	 */
	public boolean turnOnTotp(String userId, SecretReference setupSecret, List<SecretReference> recoveryCodes,
			long timeStep) {
		return users.turnOnTotpIfSetupUnchanged(userId, setupSecret, recoveryCodes, timeStep) == 1;
	}

	/**
	 * Accepts the time step of a TOTP code for a user of the current tenant who has TOTP on: the user document holds the
	 * time step as its last accepted one, and the wrong-code count of the TOTP block is 0. The change is 1 conditional
	 * update. It does nothing when the time step is not later than the last accepted one, so core accepts each TOTP code
	 * 1 time, also when 2 requests with the same code run at the same time. It does nothing for a user without TOTP on,
	 * for a user whose TOTP secret is not the one that the caller compared the TOTP code with, so that a TOTP code of an
	 * old TOTP secret cannot pass after the user got a new one, and for a user whose TOTP block is on.
	 *
	 * @param userId         the ID of the user
	 * @param comparedSecret the secret reference of the TOTP secret that the caller compared the TOTP code with
	 * @param timeStep       the time step of the TOTP code that the caller accepted
	 * @return whether the time step was later than the last accepted one for that TOTP secret and the TOTP block was
	 *         off, so that the user document holds the time step now
	 */
	public boolean useTotpTimeStep(String userId, SecretReference comparedSecret, long timeStep) {
		return users.useTotpTimeStepIfLater(userId, comparedSecret, timeStep, clock.instant()) == 1;
	}

	/**
	 * Uses a recovery code of a user of the current tenant who has TOTP on: the user document no longer holds its secret
	 * reference, and the wrong-code count of the TOTP block is 0. The change is 1 conditional update. It does nothing
	 * when the user no longer holds the secret reference, so that a recovery code has 1 use, also when 2 requests with
	 * the same recovery code run at the same time. It does nothing for a user without TOTP on and for a user whose TOTP
	 * block is on. The caller deletes the secret of the recovery code after a change.
	 *
	 * @param userId       the ID of the user
	 * @param recoveryCode the secret reference of the recovery code that the caller compared the code with
	 * @return whether this call removed the secret reference
	 */
	public boolean useRecoveryCode(String userId, SecretReference recoveryCode) {
		return users.useRecoveryCodeIfUnused(userId, recoveryCode, clock.instant()) == 1;
	}

	/**
	 * Turns off TOTP for a user of the current tenant who has TOTP on: the user document holds no TOTP data, so it holds
	 * no TOTP block either, and a new setup starts the count of the wrong codes at 0. The change is 1 conditional update.
	 * It does nothing when the time step is not later than the last accepted one, so core accepts each TOTP code 1 time,
	 * also when 2 requests with the same code run at the same time. It does nothing for a user without TOTP on, for a user
	 * whose TOTP secret is not the one that the caller compared the TOTP code with, and for a user whose TOTP block is
	 * on. The caller deletes the secrets of the TOTP data that it read after a change.
	 *
	 * @param userId         the ID of the user
	 * @param comparedSecret the secret reference of the TOTP secret that the caller compared the TOTP code with
	 * @param timeStep       the time step of the TOTP code that the caller accepted
	 * @return whether this call deleted the TOTP data
	 */
	public boolean turnOffTotpWithTimeStep(String userId, SecretReference comparedSecret, long timeStep) {
		return users.unsetTotpIfTimeStepLater(userId, comparedSecret, timeStep, clock.instant()) == 1;
	}

	/**
	 * Turns off TOTP for a user of the current tenant who has TOTP on, like {@link #turnOffTotpWithTimeStep}, for a
	 * recovery code. The change does nothing when the user no longer holds the secret reference of the recovery code, so
	 * that a recovery code has 1 use, also when 2 requests with the same recovery code run at the same time.
	 *
	 * @param userId         the ID of the user
	 * @param comparedSecret the secret reference of the TOTP secret of the TOTP data that the caller read
	 * @param recoveryCode   the secret reference of the recovery code that the caller compared the code with
	 * @return whether this call deleted the TOTP data
	 */
	public boolean turnOffTotpWithRecoveryCode(String userId, SecretReference comparedSecret,
			SecretReference recoveryCode) {
		return users.unsetTotpIfRecoveryCodeUnused(userId, comparedSecret, recoveryCode, clock.instant()) == 1;
	}

	/**
	 * Takes an attempt of a user of the current tenant who has TOTP on, before core compares a code of the user, in the
	 * TOTP block of the user ({@link TotpBlock}). The attempt counts as a wrong code until a correct code sets the count
	 * to 0, and it is the only check of the block: a request that gets no attempt compares no code. The request gets no
	 * attempt during a block, and when the count is at the limit, which starts a block, so core compares at most the
	 * limit of codes of the user before a block, also when the requests run at the same time. The change is 1
	 * conditional update on the TOTP block that the call read, tried again after a change of another request.
	 *
	 * @param userId the ID of the user
	 * @param limit  the number of wrong codes that starts the block, from the setting of the installation
	 * @return the state of the TOTP block that holds the attempt, for {@link #endTotpAttemptWithWrongCode}; empty when
	 *         the request gets no attempt
	 * @throws NoSuchElementException when the user does not exist or has TOTP off
	 * @throws IllegalStateException  when the requests that run at the same time change the TOTP block on each try
	 */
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

	/**
	 * Ends an attempt with a wrong code: a TOTP code or a recovery code that is not correct, or a correct one that the
	 * update of its use refused. The count of the attempt is already in the TOTP block, so a wrong code below the limit
	 * writes nothing. The wrong code of the attempt that reached the limit writes the start of the block, in 1 update that
	 * can overwrite a newer TOTP block. Thus of wrong codes that run at the same time, only 1 starts the block.
	 *
	 * @param userId  the ID of the user
	 * @param attempt the state that {@link #takeTotpAttempt} gave the request, not a new read
	 * @param limit   the number of wrong codes that starts the block
	 * @return whether the wrong code started the TOTP block
	 */
	public boolean endTotpAttemptWithWrongCode(String userId, TotpBlock attempt, int limit) {
		Instant now = clock.instant();
		TotpBlock ended = attempt.afterWrongCode(limit, now);
		if (!ended.isBlockedAt(now)) {
			return false;
		}
		users.replaceTotpBlock(userId, ended);
		return true;
	}

	/**
	 * Sets the wrong-code count of the TOTP block of a user of the current tenant to 0, for a correct code that core
	 * refuses for another reason than the code, for example a locked user: the attempt of the request does not stay
	 * counted as a wrong code. The change is 1 conditional update. It does nothing for a user without TOTP on and for a
	 * user whose TOTP block is on.
	 *
	 * @param userId the ID of the user
	 * @return whether the user has TOTP on and no TOTP block, so that the count is 0 now
	 */
	public boolean resetWrongTotpCodes(String userId) {
		return users.resetWrongCodesIfNoBlock(userId, clock.instant()) == 1;
	}

}
