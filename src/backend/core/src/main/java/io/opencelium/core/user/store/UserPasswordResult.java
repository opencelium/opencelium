package io.opencelium.core.user.store;

/** The result of the replacement of the password of an OpenCelium user by an admin. */
public sealed interface UserPasswordResult {

	/**
	 * The store replaced the password hash of a local OpenCelium user. The lock state, the roles, the email and the TOTP
	 * data stay.
	 *
	 * @param userId the user ID of the OpenCelium user as the user document holds it, which can differ in letter case
	 *               from the text that the caller gave
	 */
	record Replaced(String userId) implements UserPasswordResult {

	}

	/** The current tenant has no OpenCelium user with the user ID. The store changed nothing. */
	record NotFound() implements UserPasswordResult {

	}

	/**
	 * The OpenCelium user does not log in with a password in core: it has no password, or a link to an LDAP directory or
	 * to an IdP. The store changed nothing.
	 */
	record NotLocal() implements UserPasswordResult {

	}

}
