package io.opencelium.core.user.store;

import java.util.Objects;

/**
 * The user ID and the username of 1 OpenCelium user, and nothing else of the user, so that no email, role, lock state
 * or password hash reaches a part that only names users.
 *
 * @param id       the user ID
 * @param username the username
 */
public record NamedUser(String id, String username) {

	public NamedUser {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(username, "username");
	}

}
