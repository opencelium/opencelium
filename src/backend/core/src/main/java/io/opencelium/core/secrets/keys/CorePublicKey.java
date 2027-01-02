package io.opencelium.core.secrets.keys;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "core-public-key", propagate = false)
public final class CorePublicKey {

	private final JobMessageKeysLoader loader;

	/// Reads the key at each call and not here: the loader puts it into memory only after all beans exist.
	CorePublicKey(JobMessageKeysLoader loader) {
		this.loader = loader;
	}

	public byte[] encoded() {
		throw new UnsupportedOperationException();
	}

}
