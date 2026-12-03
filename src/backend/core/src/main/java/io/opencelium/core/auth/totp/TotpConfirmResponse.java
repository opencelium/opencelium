package io.opencelium.core.auth.totp;

import java.util.List;

/**
 * The response to the confirmation of a TOTP setup.
 *
 * @param recoveryCodes the new recovery codes, each a text of 10 digits
 */
record TotpConfirmResponse(List<String> recoveryCodes) {

	TotpConfirmResponse {
		recoveryCodes = List.copyOf(recoveryCodes);
	}

	/** Without the recovery codes: Spring writes the body of a response to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpConfirmResponse[recoveryCodes=****]";
	}

}
