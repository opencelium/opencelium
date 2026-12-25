package io.opencelium.execution.secrets;

import java.util.Optional;

/**
 * Opens the bytes of a job message with the keys of the engine. It examines the signature of core before it decrypts, so
 * bytes that core did not sign cost no decryption.
 */
public final class JobMessageOpen {

	private final EngineKeys keys;

	/** @param keys the keys of the engine; each open asks for them again */
	public JobMessageOpen(EngineKeys keys) {
		this.keys = keys;
	}

	/**
	 * @param jobMessage the bytes as the transport gave them, which can be changed or damaged
	 * @return the opened job message; nothing when the format number is unknown, when the signature is not the one of core,
	 *         and when the bytes do not decrypt or do not have the form of a job message
	 */
	public Optional<OpenedJobMessage> open(byte[] jobMessage) {
		throw new UnsupportedOperationException();
	}

}
