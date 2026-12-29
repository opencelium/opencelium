package io.opencelium.core.secrets.keys;

import java.security.PrivateKey;
import java.security.PublicKey;

import io.opencelium.execution.secrets.EngineKeys;

final class LoadedEngineKeys implements EngineKeys {

	private final JobMessageKeysLoader loader;

	/** Reads the key at each call and not here: the loader puts it into memory only after all beans exist. */
	LoadedEngineKeys(JobMessageKeysLoader loader) {
		this.loader = loader;
	}

	@Override
	public PrivateKey engineKey() {
		return loader.keyPair(JobMessageKeyPurpose.ENGINE).privateKey();
	}

	@Override
	public PublicKey coreKey() {
		return loader.keyPair(JobMessageKeyPurpose.SIGNATURE).publicKey();
	}

}
