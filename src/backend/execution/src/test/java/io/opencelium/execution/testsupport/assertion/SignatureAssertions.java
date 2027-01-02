package io.opencelium.execution.testsupport.assertion;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

public final class SignatureAssertions {

	private SignatureAssertions() {
	}

	/// The key has its X.509 form.
	public static boolean isSignatureOf(byte[] signatureKey, byte[] bytes, byte[] signature) {
		try {
			Signature check = Signature.getInstance("Ed25519");
			check.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(signatureKey)));
			check.update(bytes);
			return check.verify(signature);
		}
		catch (GeneralSecurityException ex) {
			throw new AssertionError("The key or the signature is not one of Ed25519.", ex);
		}
	}

}
