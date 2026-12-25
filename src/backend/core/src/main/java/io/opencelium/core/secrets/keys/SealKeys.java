package io.opencelium.core.secrets.keys;

import java.security.PrivateKey;
import java.security.PublicKey;

/**
 * The 2 keys that make a job message: the ones that the start of core put into memory. They are the other halves of the
 * keys that the engine uses to open it.
 */
public final class SealKeys {

	private final JobMessageKeysLoader loader;

	/** @param loader the owner of the key pairs; each call reads them again, because they come after all beans exist */
	SealKeys(JobMessageKeysLoader loader) {
		this.loader = loader;
	}

	/** @return the public key of the engine, for X25519, which encrypts the key of a run */
	public PublicKey engineKey() {
		return loader.keyPair(JobMessageKeyPurpose.ENGINE).publicKey();
	}

	/** @return the private key of core, for Ed25519, which signs a job message: a new key object for 1 operation */
	public PrivateKey coreKey() {
		return loader.keyPair(JobMessageKeyPurpose.SIGNATURE).privateKey();
	}

}
