package io.opencelium.core.auth.totp;

/** The result of the end of TOTP of an OpenCelium user. */
sealed interface TotpDisableResult {

	/** The password and the code were correct: the user has no TOTP data any more. */
	record TurnedOff() implements TotpDisableResult {

	}

	/**
	 * Core refused the end of TOTP: TOTP stays on.
	 *
	 * @param refusal why core refused it
	 * @param reason  the reason for the log, with the ID of the OpenCelium user; never a password, a code, a recovery
	 *                code or a TOTP secret
	 */
	record Refused(DisableRefusal refusal, String reason) implements TotpDisableResult {

	}

	/** Why core refused the end of TOTP. */
	enum DisableRefusal {

		/** The user of the session does not exist any more. */
		USER_DELETED,

		/** The user has no TOTP on: it has no TOTP data, or its setup is not confirmed. */
		TOTP_OFF,

		/** The password is not the password of the user. Core took no attempt and compared no code. */
		WRONG_PASSWORD,

		/** The code is not correct, or core accepted it before. */
		WRONG_CODE,

		/** The TOTP block of the user is on, or the wrong code of this request started it: core accepts no code. */
		BLOCKED

	}

}
