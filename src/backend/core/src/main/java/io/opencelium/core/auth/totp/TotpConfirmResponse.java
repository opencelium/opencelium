package io.opencelium.core.auth.totp;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The recovery codes of the confirmed TOTP setup.")
record TotpConfirmResponse(@Schema(description = "The new recovery codes, each a text of 10 digits. Each recovery"
		+ " code ends 1 login with TOTP instead of a TOTP code.") List<String> recoveryCodes) {

	TotpConfirmResponse {
		recoveryCodes = List.copyOf(recoveryCodes);
	}

	/** Spring writes the body of a response to the log at the level DEBUG. */
	@Override
	public String toString() {
		return "TotpConfirmResponse[recoveryCodes=****]";
	}

}
