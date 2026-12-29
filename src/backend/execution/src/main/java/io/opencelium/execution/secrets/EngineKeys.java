package io.opencelium.execution.secrets;

import java.security.PrivateKey;
import java.security.PublicKey;

/** The 2 keys that an engine needs to open a job message. The host application of the engine gives the implementation. */
public interface EngineKeys {

	PrivateKey engineKey();

	PublicKey coreKey();

}
