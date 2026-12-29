package io.opencelium.core.user;

import java.util.Objects;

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

	@Override
	public String toString() {
		return "CreateAdminCommand[username=" + username + ", password=****]";
	}

}
