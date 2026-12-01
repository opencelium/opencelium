package io.opencelium.core.auth.totp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.user.UserDocument;
import io.opencelium.core.user.UserService;

/**
 * Compares a code with the unused recovery codes of a user: the end of a login with a TOTP challenge and the end of TOTP
 * use it, so that both compare in the same way.
 */
@Component
final class RecoveryCodeLookup {

	private final UserService users;

	private final SecretProvider secrets;

	RecoveryCodeLookup(UserService users, SecretProvider secrets) {
		this.users = users;
		this.secrets = secrets;
	}

	/**
	 * The secret reference of the unused recovery code of the user that is the code. Core compares the code with each
	 * unused recovery code, without a stop at a match, so that the time does not show the place of a match. The
	 * recovery code is a random value and no key, so {@link MessageDigest#isEqual} compares the bytes in constant time.
	 *
	 * @param user the user with TOTP on, as the caller read it
	 * @param code the code of the request, a text of the form of a recovery code
	 */
	Optional<SecretReference> unusedRecoveryCode(UserDocument user, String code) {
		byte[] given = code.getBytes(StandardCharsets.US_ASCII);
		try {
			SecretReference found = null;
			for (SecretReference reference : user.totp().recoveryCodes()) {
				Optional<byte[]> stored = readRecoveryCode(user.id(), reference);
				if (stored.isPresent()) {
					try {
						if (MessageDigest.isEqual(stored.get(), given)) {
							found = reference;
						}
					}
					finally {
						Arrays.fill(stored.get(), (byte) 0);
					}
				}
			}
			return Optional.ofNullable(found);
		}
		finally {
			Arrays.fill(given, (byte) 0);
		}
	}

	/**
	 * The plaintext of a recovery code of the user that the caller zeroes after use; empty when another request used the
	 * recovery code after the read of the user and deleted its secret. The secret storage stops with an
	 * {@link IllegalStateException} for a secret that does not exist, and another cause of that error stays an error.
	 */
	private Optional<byte[]> readRecoveryCode(String userId, SecretReference reference) {
		try {
			return Optional.of(secrets.read(reference));
		}
		catch (IllegalStateException ex) {
			boolean stillUnused = users.findById(userId)
				.map(user -> user.totp() != null && user.totp().recoveryCodes().contains(reference))
				.orElse(false);
			if (stillUnused) {
				throw ex;
			}
			return Optional.empty();
		}
	}

}
