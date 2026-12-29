package io.opencelium.core.user.store;

import java.util.Objects;
import java.util.Set;

public record NewUser(String username, String email, Set<String> roles, String passwordHash) {

	public NewUser {
		Objects.requireNonNull(username, "username");
		Objects.requireNonNull(passwordHash, "passwordHash");
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	/** Without the password hash, the email and the username, which can be an email. */
	@Override
	public String toString() {
		return "NewUser[roles=" + roles + "]";
	}

}
