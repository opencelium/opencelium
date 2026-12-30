package io.opencelium.core.secrets.signature;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;

@NamedInterface(name = "call-signature", propagate = false)
public final class CallSignatures {

	public static final int SIGNATURE_BYTES = 32;

	private static final String HMAC_SHA256 = "HmacSHA256";

	private final SecretProvider secrets;

	CallSignatures(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/// An error of the secret storage keeps its own exception: it must not look like an incorrect signature.
	public boolean isCorrect(SecretReference signatureKey, byte[] body, byte[] signature) {
		byte[] key = secrets.read(signatureKey);
		try {
			Mac mac = Mac.getInstance(HMAC_SHA256);
			mac.init(new SecretKeySpec(key, HMAC_SHA256));
			// Not Arrays.equals: the time must not show how much of a signature is correct.
			return MessageDigest.isEqual(mac.doFinal(body), signature);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("The JDK has no " + HMAC_SHA256 + ".", ex);
		}
		finally {
			Arrays.fill(key, (byte) 0);
		}
	}

}
