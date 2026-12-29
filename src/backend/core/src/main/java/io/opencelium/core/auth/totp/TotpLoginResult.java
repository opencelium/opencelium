package io.opencelium.core.auth.totp;

import io.opencelium.core.auth.session.IssuedTokens;

sealed interface TotpLoginResult {

	record SessionStarted(IssuedTokens tokens) implements TotpLoginResult {

	}

	record Refused(LoginRefusal refusal, String reason) implements TotpLoginResult {

	}

	enum LoginRefusal {

		TOTP_NOT_AVAILABLE,

		CHALLENGE_ENDED,

		BLOCKED,

		WRONG_CODE,

		USER_LOCKED

	}

}
