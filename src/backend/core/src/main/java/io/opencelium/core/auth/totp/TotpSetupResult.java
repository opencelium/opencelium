package io.opencelium.core.auth.totp;

import io.opencelium.core.secrets.NewTotpSecret;

/** The result of the start of the TOTP setup of an OpenCelium user. */
sealed interface TotpSetupResult {

	/**
	 * The user has an unconfirmed setup with a new TOTP secret.
	 *
	 * @param secret the new TOTP secret, which the caller shows 1 time; its text shows no TOTP secret
	 */
	record Started(NewTotpSecret secret) implements TotpSetupResult {

	}

	/**
	 * Core refused the start of the setup: the TOTP data of the user stays.
	 *
	 * @param refusal why core refused it
	 * @param reason  the reason for the log, with the ID of the OpenCelium user; never a TOTP secret
	 */
	record Refused(SetupRefusal refusal, String reason) implements TotpSetupResult {

	}

	/** Why core refused the start of a setup. */
	enum SetupRefusal {

		/**
		 * The deployment mode has no TOTP of core, or the user is not a local OpenCelium user: it has an OIDC link or no
		 * password in core.
		 */
		TOTP_NOT_AVAILABLE,

		/** The user of the session does not exist any more. */
		USER_DELETED,

		/** The user has TOTP on. */
		TOTP_ON

	}

}
