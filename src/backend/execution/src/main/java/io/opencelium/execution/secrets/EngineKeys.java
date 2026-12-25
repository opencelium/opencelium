package io.opencelium.execution.secrets;

import java.security.PrivateKey;
import java.security.PublicKey;

/** The 2 keys that an engine needs to open a job message. The host application of the engine gives the implementation. */
public interface EngineKeys {

	/** @return the private key of the engine, for X25519: a new key object for 1 operation */
	PrivateKey engineKey();

	/** @return the public key of core, for Ed25519, which proves the signature of a job message */
	PublicKey coreKey();

}
