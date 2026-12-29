package io.opencelium.core.auth.totp;

sealed interface TotpDisableResult {

	record TurnedOff() implements TotpDisableResult {

	}

	record Refused(DisableRefusal refusal, String reason) implements TotpDisableResult {

	}

	enum DisableRefusal {

		USER_DELETED,

		TOTP_OFF,

		WRONG_PASSWORD,

		WRONG_CODE,

		BLOCKED

	}

}
