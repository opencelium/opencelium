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

	public PublicKey engineKey() {
		return loader.keyPair(JobMessageKeyPurpose.ENGINE).publicKey();
	}

	public PrivateKey coreKey() {
		return loader.keyPair(JobMessageKeyPurpose.SIGNATURE).privateKey();
	}

}
