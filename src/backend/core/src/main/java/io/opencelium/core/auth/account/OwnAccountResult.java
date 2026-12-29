package io.opencelium.core.auth.account;

sealed interface OwnAccountResult {

	record Changed() implements OwnAccountResult {

	}

	record Refused(Refusal refusal, String reason) implements OwnAccountResult {

	}

	enum Refusal {

		NOT_LOCAL_USER,

		INVALID_PASSWORD,

		INVALID_EMAIL,

		WRONG_PASSWORD,

		USER_DELETED,

		USER_LOCKED,

		EMAIL_TAKEN

	}

}
