package io.opencelium.core.secrets.run;

import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.function.Supplier;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.transport.JobMessage;

/**
 * Makes the bytes that the engine gets from the data of a run: compressed, encrypted with a new key for the run, and
 * signed by core. Only the format number and the run ID stay readable.
 */
@NamedInterface(name = "job-message", propagate = false)
public final class JobMessageSeal {

	private final Supplier<PublicKey> engineKey;

	private final Supplier<PrivateKey> coreKey;

	/**
	 * @param engineKey the X25519 public key of the engine, which encrypts the key of the run; it is read at each call
	 * @param coreKey   the Ed25519 private key of core, which signs the bytes; a new key object for each call
	 */
	JobMessageSeal(Supplier<PublicKey> engineKey, Supplier<PrivateKey> coreKey) {
		this.engineKey = engineKey;
		this.coreKey = coreKey;
	}

	/**
	 * Each call makes a new key, so 2 calls never give the same bytes.
	 *
	 * @param message the data of 1 run
	 * @return the complete bytes for the transport
	 */
	public byte[] seal(JobMessage message) {
		throw new UnsupportedOperationException();
	}

}
