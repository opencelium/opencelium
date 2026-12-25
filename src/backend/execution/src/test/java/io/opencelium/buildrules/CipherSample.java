package io.opencelium.buildrules;

import java.security.GeneralSecurityException;

import javax.crypto.Cipher;

/** Breaks the rule "cryptography only in core.secrets and execution.secrets": a cipher outside the 2 packages. */
class CipherSample {

	Cipher cipher() throws GeneralSecurityException {
		return Cipher.getInstance("AES/GCM/NoPadding");
	}

}
