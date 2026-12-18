package io.opencelium.core.user;

/** The states of the TOTP second factor of a user. */
public enum TotpState {

	/** A TOTP setup started with a new TOTP secret, and the user did not confirm it. */
	SETUP,

	/** The user confirmed the TOTP setup with a TOTP code, so each login needs a TOTP code or a recovery code. */
	ON

}
