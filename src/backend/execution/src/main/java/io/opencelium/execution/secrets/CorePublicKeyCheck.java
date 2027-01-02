package io.opencelium.execution.secrets;

import java.security.NoSuchAlgorithmException;
import java.security.spec.InvalidKeySpecException;
import java.util.Optional;

import io.opencelium.common.transport.CorePublicKeyMessage;

/// A worker examines the public key of a core with it, as it comes from the broker and as it is in a file.
public final class CorePublicKeyCheck {

	/// Each person with the broker login can send bytes, so a larger message costs no read.
	private static final int LARGEST_MESSAGE = 1024;

	private CorePublicKeyCheck() {
	}

	/// Empty for a message without the public key of a core.
	public static Optional<byte[]> publicKeyIn(byte[] message) {
		if (message.length > LARGEST_MESSAGE) {
			return Optional.empty();
		}
		return CorePublicKeyMessage.read(message).filter(CorePublicKeyCheck::isPublicKeyOfACore);
	}

	/// Core signs with this kind of key, so with another one, a worker could check no message of core.
	public static boolean isPublicKeyOfACore(byte[] encoded) {
		try {
			HeartbeatCheck.publicKeyOf(JobMessageOpen.SIGNATURE, encoded);
			return true;
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("The algorithm of the key of core is not available in this JVM.", ex);
		}
		catch (InvalidKeySpecException refused) {
			return false;
		}
	}

}
