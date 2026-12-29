package io.opencelium.core.authz;

import java.util.Set;

/**
 * The lock state and the roles of an OpenCelium user as the database of the current tenant holds them now. A session
 * JWT keeps the roles of its login until it expires, so a rule that must see a lock or a removed role at once reads
 * this value.
 */
public record StoredSender(boolean locked, Set<String> roles) {

	public StoredSender {
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

}
