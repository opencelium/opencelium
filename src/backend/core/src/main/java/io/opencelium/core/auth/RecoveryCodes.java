package io.opencelium.core.auth;

import java.util.List;

/**
 * Makes the recovery codes of a confirmed TOTP setup: 10 random codes of 10 digits each. A recovery code replaces a
 * TOTP code 1 time when the person does not have the authenticator app.
 */
final class RecoveryCodes {

	/** @return 10 new distinct recovery codes, each a text of 10 digits */
	List<String> generate() {
		throw new UnsupportedOperationException("not implemented yet");
	}

}
