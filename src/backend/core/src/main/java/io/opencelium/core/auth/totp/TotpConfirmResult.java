package io.opencelium.core.auth.totp;

import java.util.List;

/** The result of the confirmation of the TOTP setup of an OpenCelium user. */
sealed interface TotpConfirmResult {

	/** The TOTP code was correct: the user has TOTP on. */
	record TurnedOn(List<String> recoveryCodes) implements TotpConfirmResult {

		public TurnedOn {
			recoveryCodes = List.copyOf(recoveryCodes);
		}

		@Override
		public String toString() {
			return "TurnedOn[recoveryCodes=****]";
		}

	}

	/**
	 * Core refused the confirmation: the user document did not change, and a new try is possible.
	 *
	 * @param reason  the reason for the log, with the ID of the OpenCelium user; never a TOTP code, a recovery code or
	 *                a TOTP secret
	 */
	record Refused(ConfirmRefusal refusal, String reason) implements TotpConfirmResult {

	}

	/** Why core refused a confirmation. */
	enum ConfirmRefusal {

		/** The user of the session does not exist any more. */
		USER_DELETED,

		/** The user has no unconfirmed setup: it started none, or it has TOTP on. */
		NO_SETUP,

		/** The TOTP code is not a code of the TOTP secret of the setup. */
		WRONG_CODE

	}

}
