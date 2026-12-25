package io.opencelium.core.secrets.keys;

import java.security.PrivateKey;
import java.security.PublicKey;

import io.opencelium.execution.secrets.EngineKeys;

/** The keys of the engine that runs in core: the ones that the start of core put into memory. */
final class LoadedEngineKeys implements EngineKeys {

	private final JobMessageKeysLoader loader;

	/** @param loader the owner of the key pairs; each call reads them again, because they come after all beans exist */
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
