package io.opencelium.core.auth.totp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserService;

@Component
final class RecoveryCodeLookup {

	private final UserService users;

	private final SecretProvider secrets;

	RecoveryCodeLookup(UserService users, SecretProvider secrets) {
		this.users = users;
		this.secrets = secrets;
	}

	Optional<SecretReference> unusedRecoveryCode(UserAccount user, String code) {
		byte[] given = code.getBytes(StandardCharsets.US_ASCII);
		try {
			SecretReference found = null;
			for (SecretReference reference : user.totp().recoveryCodes()) {
				Optional<byte[]> stored = readRecoveryCode(user.id(), reference);
				if (stored.isPresent()) {
					try {
						// No stop at a match, so that the time does not show the place of the match.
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

	private Optional<byte[]> readRecoveryCode(String userId, SecretReference reference) {
		try {
			return Optional.of(secrets.read(reference));
		}
		catch (IllegalStateException ex) {
			// The secret storage gives this exception also for a secret that does not exist: another request can have
			// used the recovery code and deleted its secret after the read of the user.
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
