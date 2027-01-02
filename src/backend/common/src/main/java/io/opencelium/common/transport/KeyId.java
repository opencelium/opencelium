package io.opencelium.common.transport;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class KeyId {

	private KeyId() {
	}

	/// The ID that names the owner of the public keys, so it must stay the same after each update.
	public static String of(byte[]... publicKeys) {
		try {
			MessageDigest hash = MessageDigest.getInstance("SHA-256");
			for (byte[] key : publicKeys) {
				hash.update(key);
			}
			return HexFormat.of().formatHex(hash.digest());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Each JVM has SHA-256.", ex);
		}
	}

}
