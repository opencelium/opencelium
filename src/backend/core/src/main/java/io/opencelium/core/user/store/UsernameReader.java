package io.opencelium.core.user.store;

import java.util.List;

import org.springframework.stereotype.Service;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The entry of the store part for the other parts of the user feature that list users: it gives the user ID and the
 * username of each OpenCelium user of the current tenant and nothing else of the users. Another feature cannot use it,
 * because the sub-package of this class has no name for other features.
 */
@Service
public final class UsernameReader {

	private final UserRepository users;

	UsernameReader(UserRepository users) {
		this.users = users;
	}

	/**
	 * Reads the user ID and the username of each OpenCelium user of the current tenant in 1 query, also of a locked
	 * OpenCelium user and of an OpenCelium user without a password. An OpenCelium user of another tenant is not in the
	 * result.
	 *
	 * @return the OpenCelium users of the current tenant, in no defined order
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public List<NamedUser> readAll() {
		return users.findAllNamed();
	}

}
