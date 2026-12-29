package io.opencelium.core.secrets.keys;

import java.security.PrivateKey;
import java.security.PublicKey;

public final class SealKeys {

	private final JobMessageKeysLoader loader;

	/** Reads the key at each call and not here: the loader puts it into memory only after all beans exist. */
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
