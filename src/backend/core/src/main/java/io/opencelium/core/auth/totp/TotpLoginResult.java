package io.opencelium.core.auth.totp;

import io.opencelium.core.auth.session.IssuedTokens;

/** The result of the end of a login with a TOTP challenge and a code. */
sealed interface TotpLoginResult {

	/**
	 * The code was correct, and core did not accept it before: a session started.
	 *
	 * @param tokens the session JWT and the refresh token of the new session
	 */
	record SessionStarted(IssuedTokens tokens) implements TotpLoginResult {

	}

	/**
	 * Core refused the end of the login: no session started.
	 *
	 * @param refusal why core refused it
	 * @param reason  the reason for the log, with the ID of the OpenCelium user when core knows it; never a TOTP
	 *                challenge, a code, a recovery code or a token
	 */
	record Refused(LoginRefusal refusal, String reason) implements TotpLoginResult {

	}

	/** Why core refused the end of a login. */
	enum LoginRefusal {

		/** The deployment mode has no TOTP of core. */
		TOTP_NOT_AVAILABLE,

		/**
		 * Core does not know the TOTP challenge, it reached its end, another request used it first, or its user does
		 * not exist or has TOTP off any more. The person logs in again with the password.
		 */
		CHALLENGE_ENDED,

		/** The TOTP block of the user is on, or the wrong code of this request started it: core accepts no code. */
		BLOCKED,

		/** The code is not correct, or core accepted it before. The TOTP challenge stays valid. */
		WRONG_CODE,

		/** The code was correct, and the user is locked. */
		USER_LOCKED

	}

}
