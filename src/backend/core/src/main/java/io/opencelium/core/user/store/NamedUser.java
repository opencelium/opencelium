package io.opencelium.core.user.store;

import java.util.Objects;

public record NamedUser(String id, String username) {

	public NamedUser {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(username, "username");
	}

}
