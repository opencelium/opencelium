package io.opencelium.core.testsupport.fixture;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Optional;

import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;

/**
 * The 2 key pairs of the job messages, for a unit test of the seal: the one of an engine, and the one of the signature of
 * a core. The seal gets a public and a private key, and the engine opens the bytes with the 2 other ones.
 */
public record JobMessageKeys(KeyPair engine, KeyPair core) {

	private static final String ENGINE = "X25519";

	private static final String CORE = "Ed25519";

	/** 2 new key pairs. */
	public static JobMessageKeys generate() {
		return new JobMessageKeys(newKeyPair(ENGINE), newKeyPair(CORE));
	}

	/** Another engine that knows the same core. */
	public JobMessageKeys withAnotherEngine() {
		return new JobMessageKeys(newKeyPair(ENGINE), core);
	}

	/** The same engine, which knows another core. */
	public JobMessageKeys withAnotherCore() {
		return new JobMessageKeys(engine, newKeyPair(CORE));
	}

	/** The key for the seal that encrypts the key of a run. */
	public PublicKey ofTheEngine() {
		return engine.getPublic();
	}

	/** The key for the seal that signs a job message. */
	public PrivateKey ofTheCore() {
		return core.getPrivate();
	}

	/** Opens the bytes as the engine does it; nothing when the engine refuses them. */
	public Optional<OpenedJobMessage> open(byte[] jobMessage) {
		return new JobMessageOpen(new Keys(engine.getPrivate(), core.getPublic())).open(jobMessage);
	}

	private static KeyPair newKeyPair(String algorithm) {
		try {
			return KeyPairGenerator.getInstance(algorithm).generateKeyPair();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private record Keys(PrivateKey engineKey, PublicKey coreKey) implements EngineKeys {

	}

}
