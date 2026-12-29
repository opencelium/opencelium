package io.opencelium.execution.secrets;

import java.security.PrivateKey;
import java.security.PublicKey;

public interface EngineKeys {

	PrivateKey engineKey();

	PublicKey coreKey();

}
