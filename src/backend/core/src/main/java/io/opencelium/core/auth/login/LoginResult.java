package io.opencelium.core.auth.login;

import io.opencelium.core.auth.session.IssuedTokens;

/** The result of a login with a name and a password. */
sealed interface LoginResult {

	/**
	 * The name and the password were correct, and the OpenCelium user has no second factor: a session started.
	 *
	 * @param tokens the session JWT and the refresh token of the new session
	 */
	record SessionStarted(IssuedTokens tokens) implements LoginResult {

	}

	/**
	 * The name and the password were correct, and the OpenCelium user has TOTP on: no session started yet.
	 *
	 * @param totpChallenge the TOTP challenge, which the HTTP client gives back with a code at the end of the login;
	 *                      {@link #toString()} does not show it
	 */
	record TotpRequired(String totpChallenge) implements LoginResult {

		@Override
		public String toString() {
			return "TotpRequired[totpChallenge=****]";
		}

	}

	/** The login strategies refused the name and the password: no session started. */
	record Refused(Refusal refusal) implements LoginResult {

	}

	/** Why the login strategies refused a login. */
	enum Refusal {

		/** No OpenCelium user has the name, or the password is not correct: 1 refusal, so it does not show which. */
		WRONG_NAME_OR_PASSWORD,

		/** The OpenCelium user is locked, and the password was correct. */
		USER_LOCKED,

		/** The deployment mode has no login strategy for a password. */
		NO_LOGIN_STRATEGY,

		/** No LDAP server answered an LDAP login: the same login can succeed later. */
		LDAP_UNAVAILABLE,

		/**
		 * An LDAP login got no place, because others still wait for the LDAP servers: the same login can succeed later.
		 */
		LDAP_BUSY,

		/**
		 * The LDAP password was correct, and the new LDAP OpenCelium user would get the username of another OpenCelium
		 * user.
		 */
		USERNAME_TAKEN,

		/**
		 * The LDAP password was correct, and the new LDAP OpenCelium user would get the email of another OpenCelium
		 * user.
		 */
		EMAIL_TAKEN,

		/** A login strategy refused the login for another reason. */
		OTHER

	}

}
