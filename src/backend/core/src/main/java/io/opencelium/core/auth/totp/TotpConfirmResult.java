package io.opencelium.core.auth.totp;

import java.util.List;

sealed interface TotpConfirmResult {

	record TurnedOn(List<String> recoveryCodes) implements TotpConfirmResult {

		public TurnedOn {
			recoveryCodes = List.copyOf(recoveryCodes);
		}

		@Override
		public String toString() {
			return "TurnedOn[recoveryCodes=****]";
		}

	}

	record Refused(ConfirmRefusal refusal, String reason) implements TotpConfirmResult {

	}

	enum ConfirmRefusal {

		USER_DELETED,

		NO_SETUP,

		WRONG_CODE

	}

}
