package io.opencelium.core.user;

import java.util.Objects;

/**
 * Input for {@link UserService#createAdmin}. It names no tenant: the admin belongs to the current tenant. The service
 * zeroes {@code password} once it is hashed.
 */
public record CreateAdminCommand(String username, char[] password) {

	public CreateAdminCommand {
		Objects.requireNonNull(username, "username");
		Objects.requireNonNull(password, "password");
		if (username.isBlank()) {
			throw new IllegalArgumentException("The username must not be blank.");
		}
		if (password.length == 0) {
			throw new IllegalArgumentException("The password must not be empty.");
		}
	}

	/** Without the password. */
	@Override
	public String toString() {
		return "CreateAdminCommand[username=" + username + ", password=****]";
	}

}
