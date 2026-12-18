package io.opencelium.core.user.store;

/** The result of the change of an OpenCelium user by an admin. */
public sealed interface UserChangeResult {

	/**
	 * The store kept the change.
	 *
	 * @param user the OpenCelium user with the new values
	 */
	record Changed(ManagedUser user) implements UserChangeResult {

	}

	/** The current tenant has no OpenCelium user with the user ID. The store changed nothing. */
	record NotFound() implements UserChangeResult {

	}

	/**
	 * Another OpenCelium user of the tenant has the new email as its email in any letter case, or in lower case as its
	 * username. The store changed nothing.
	 */
	record EmailTaken() implements UserChangeResult {

	}

	/**
	 * The change names roles that differ from the stored roles, and the OpenCelium user has no password and a link to an
	 * LDAP directory or to an IdP with role mapping: its next login sets its roles again. The store changed nothing.
	 */
	record RolesSetByLogin() implements UserChangeResult {

	}

	/**
	 * The change would leave the tenant without an unlocked OpenCelium user with the role {@code ADMIN}. The store undid
	 * the change as far as it can: the lock state and the roles come back, and a field keeps a newer write, or the
	 * email of the change when another user took the old email.
	 */
	record LastAdmin() implements UserChangeResult {

	}

}
