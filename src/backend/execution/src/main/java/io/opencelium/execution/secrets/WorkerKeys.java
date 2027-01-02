package io.opencelium.execution.secrets;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.Signature;

import io.opencelium.common.transport.WorkerPublicKeys;

public final class WorkerKeys {

	static final String ENCRYPTION = "X25519";

	static final String SIGNATURE = "Ed25519";

	private final KeyPair encryption;

	private final KeyPair signature;

	WorkerKeys(KeyPair encryption, KeyPair signature) {
		this.encryption = encryption;
		this.signature = signature;
	}

	static WorkerKeys generate() {
		try {
			return new WorkerKeys(KeyPairGenerator.getInstance(ENCRYPTION).generateKeyPair(),
					KeyPairGenerator.getInstance(SIGNATURE).generateKeyPair());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("An algorithm of the keys of a worker is not available in this JVM.", ex);
		}
	}

	public WorkerPublicKeys publicKeys() {
		return new WorkerPublicKeys(encryption.getPublic().getEncoded(), signature.getPublic().getEncoded());
	}

	public byte[] sign(byte[] bytes) {
		try {
			Signature signer = Signature.getInstance(SIGNATURE);
			signer.initSign(signature.getPrivate());
			signer.update(bytes);
			return signer.sign();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("A signature with the key of the worker failed.", ex);
		}
	}

	/// With the private keys, only for the key file.
	KeyPair encryption() {
		return encryption;
	}

	KeyPair signature() {
		return signature;
	}

}
