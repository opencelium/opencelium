package io.opencelium.core.user;

import java.util.Collection;
import java.util.Map;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The usernames of the users of the current tenant, by user ID. A feature that shows the owner of its data uses this
 * service, not {@link UserService}: it gets the usernames and nothing else of a user, so no password hash, email or
 * TOTP field can reach its responses. The name {@code user::username-lookup} opens only this class to such a feature.
 */
@NamedInterface(name = "username-lookup", propagate = false)
@Service
public class UsernameLookup {

	private final UserRepository users;

	UsernameLookup(UserRepository users) {
		this.users = users;
	}

	/**
	 * The username of each user of the current tenant whose ID is among the user IDs, read in 1 query, so that each
	 * username is the current one. An ID without a user of the current tenant has no entry, also the ID of a user of
	 * another tenant.
	 *
	 * @return the usernames by user ID; empty when no user ID is given
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public Map<String, String> usernamesOf(Collection<String> userIds) {
		return users.findUsernamesByIds(userIds);
	}

}
