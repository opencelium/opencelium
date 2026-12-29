package io.opencelium.core.auth.totp;

import io.opencelium.core.secrets.NewTotpSecret;

sealed interface TotpSetupResult {

	record Started(NewTotpSecret secret) implements TotpSetupResult {

	}

	record Refused(SetupRefusal refusal, String reason) implements TotpSetupResult {

	}

	enum SetupRefusal {

		TOTP_NOT_AVAILABLE,

		USER_DELETED,

		TOTP_ON

	}

}
