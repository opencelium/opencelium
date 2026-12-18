package io.opencelium.core.user.admin;

/** The result of the reset of the password of an OpenCelium user by an admin. */
sealed interface PasswordResetResult {

	/**
	 * Core replaced the password and ended each session of the OpenCelium user.
	 *
	 * @param password the generated password of the OpenCelium user, which only the response of the reset shows. The
	 *                 caller zeroes it after the response.
	 */
	record Reset(GeneratedPassword password) implements PasswordResetResult {

	}

	/** The current tenant has no OpenCelium user with the user ID. Core changed nothing. */
	record NotFound() implements PasswordResetResult {

	}

	/**
	 * The OpenCelium user has no password in core, or a link to an LDAP directory or to an IdP, so it logs in there.
	 * Core changed nothing.
	 */
	record NotLocalUser() implements PasswordResetResult {

	}

}
