package io.opencelium.common.transport;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/// Each key has its X.509 form.
public record WorkerPublicKeys(byte[] encryptionKey, byte[] signatureKey) {

	/// Core names each worker with this ID, so it must stay the same after each update.
	public String workerId() {
		try {
			MessageDigest hash = MessageDigest.getInstance("SHA-256");
			hash.update(encryptionKey);
			hash.update(signatureKey);
			return HexFormat.of().formatHex(hash.digest());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Each JVM has SHA-256.", ex);
		}
	}

}
