package io.opencelium.core.user;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.secret.SecretReference;

/**
 * No operation deletes a secret. The caller deletes after {@code true} the secrets that the user document no longer
 * names, after {@code false} the new ones that it made for the call, and after an exception none: the write can have
 * changed the user.
 */
public interface UserTotpService {

	boolean holdsTotpSecret(String userId, SecretReference secret);

	/** {@code replaced} is {@code null} for a user without TOTP data. */
	boolean startTotpSetup(String userId, SecretReference replaced, SecretReference secret);

	boolean turnOnTotp(String userId, SecretReference setupSecret, List<SecretReference> recoveryCodes, long timeStep);

	boolean useTotpTimeStep(String userId, SecretReference comparedSecret, long timeStep);

	boolean useRecoveryCode(String userId, SecretReference recoveryCode);

	boolean turnOffTotpWithTimeStep(String userId, SecretReference comparedSecret, long timeStep);

	boolean turnOffTotpWithRecoveryCode(String userId, SecretReference comparedSecret, SecretReference recoveryCode);

	/**
	 * For a user with TOTP on, before the comparison of each code: a request without an attempt compares none, else the
	 * limit would not hold for requests at the same time. The attempt counts as a wrong code until a correct code sets
	 * the count to 0. The confirmation of a setup takes no attempt.
	 */
	Optional<TotpBlock> takeTotpAttempt(String userId, int limit);

	/**
	 * {@code attempt} is the result of {@link #takeTotpAttempt} and not a new read: of wrong codes at the same time,
	 * only the one with the last attempt starts the block.
	 */
	boolean endTotpAttemptWithWrongCode(String userId, TotpBlock attempt, int limit);

	boolean resetWrongTotpCodes(String userId);

}
