package io.opencelium.core.authz;

import java.util.Set;

public record StoredSender(boolean locked, Set<String> roles) {

	public StoredSender {
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

}
