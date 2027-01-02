package io.opencelium.execution.secrets;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.Optional;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.common.transport.HeartbeatMessage;
import io.opencelium.common.transport.WorkerName;
import io.opencelium.common.transport.WorkerPublicKeys;

public final class HeartbeatCheck {

	/// Each person with the broker login can send bytes, so a larger message costs no read.
	private static final int LARGEST_HEARTBEAT = 8 * 1024;

	/// The form of a key ID.
	private static final Pattern CORE_ID = Pattern.compile("[0-9a-f]{64}");

	private HeartbeatCheck() {
	}

	/// Empty for a message that is no correct heartbeat. The proof shows only that the sender has the private key of the
	/// public key in the message, not that somebody trusts this sender.
	public static Optional<Heartbeat> heartbeatIn(byte[] message) {
		if (message.length > LARGEST_HEARTBEAT) {
			return Optional.empty();
		}
		return HeartbeatMessage.read(message)
			.filter(received -> WorkerName.isCorrect(received.heartbeat().name())
					&& isCoreId(received.heartbeat().coreId()) && isProven(received))
			.map(HeartbeatMessage.Signed::heartbeat);
	}

	private static boolean isCoreId(@Nullable String coreId) {
		return coreId == null || CORE_ID.matcher(coreId).matches();
	}

	private static boolean isProven(HeartbeatMessage.Signed received) {
		WorkerPublicKeys keys = received.heartbeat().publicKeys();
		try {
			// Read only to refuse bytes that are no key: core later encrypts for the worker with this key.
			publicKeyOf(WorkerKeys.ENCRYPTION, keys.encryptionKey());
			Signature check = Signature.getInstance(WorkerKeys.SIGNATURE);
			check.initVerify(publicKeyOf(WorkerKeys.SIGNATURE, keys.signatureKey()));
			check.update(received.signedBytes());
			return check.verify(received.signature());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("An algorithm of the keys of a worker is not available in this JVM.", ex);
		}
		catch (GeneralSecurityException refused) {
			return false;
		}
	}

	static PublicKey publicKeyOf(String algorithm, byte[] encoded)
			throws NoSuchAlgorithmException, InvalidKeySpecException {
		return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(encoded));
	}

}
