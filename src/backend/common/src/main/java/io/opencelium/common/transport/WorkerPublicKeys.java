package io.opencelium.common.transport;

/// Each key has its X.509 form.
public record WorkerPublicKeys(byte[] encryptionKey, byte[] signatureKey) {

	public String workerId() {
		return KeyId.of(encryptionKey, signatureKey);
	}

}
