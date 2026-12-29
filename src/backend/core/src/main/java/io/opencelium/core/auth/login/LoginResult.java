package io.opencelium.core.auth.login;

import io.opencelium.core.auth.session.IssuedTokens;

sealed interface LoginResult {

	record SessionStarted(IssuedTokens tokens) implements LoginResult {

	}

	record TotpRequired(String totpChallenge) implements LoginResult {

		@Override
		public String toString() {
			return "TotpRequired[totpChallenge=****]";
		}

	}

	record Refused(Refusal refusal) implements LoginResult {

	}

	enum Refusal {

		WRONG_NAME_OR_PASSWORD,

		USER_LOCKED,

		NO_LOGIN_STRATEGY,

		LDAP_UNAVAILABLE,

		LDAP_BUSY,

		USERNAME_TAKEN,

		EMAIL_TAKEN,

		OTHER

	}

}
