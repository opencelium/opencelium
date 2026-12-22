package io.opencelium.core.authz;

import java.util.Set;

/**
 * The lock state and the roles of the OpenCelium user who sends a request, as the database of the current tenant holds
 * them now, and nothing else of the user. A session JWT keeps the roles of its login until it expires, so a rule that
 * must see a lock or a removed role at once reads this value. A rule that only refuses a deleted sender examines whether
 * the value exists, and uses nothing of it.
 *
 * @param locked whether the OpenCelium user is locked
 * @param roles  the stored roles of the OpenCelium user, for example {@link Roles#ADMIN}; empty for a user without a
 *               role
 */
public record StoredSender(boolean locked, Set<String> roles) {

	public StoredSender {
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

}
