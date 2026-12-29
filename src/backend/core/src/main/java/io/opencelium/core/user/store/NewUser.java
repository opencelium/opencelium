package io.opencelium.core.user.store;

import java.util.Objects;
import java.util.Set;

/**
 * A local OpenCelium user that an admin makes: it has a password in core and no link of an IdP or of an LDAP directory,
 * and it is not locked. The value holds the password hash and never the password.
 *
 * @param email        the email in any letter case, which the caller examined, or {@code null} for a user without an
 *                     email; the store keeps it in lower case
 * @param roles        the roles of the user; empty for a user without a role
 */
public record NewUser(String username, String email, Set<String> roles, String passwordHash) {

	public NewUser {
		Objects.requireNonNull(username, "username");
		Objects.requireNonNull(passwordHash, "passwordHash");
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	/** Without the username, the email and the password hash. */
	@Override
	public String toString() {
		return "NewUser[roles=" + roles + "]";
	}

}
