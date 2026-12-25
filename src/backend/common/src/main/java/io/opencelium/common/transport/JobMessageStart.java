package io.opencelium.common.transport;

import java.util.Optional;

/**
 * The start of the bytes of a job message: the format number and then the run ID, in readable form. The bytes of each
 * format have this start, whatever comes after it, so the engine can name the run of a job message that it cannot open.
 *
 * @param format the format number, which names the form of the data and of the bytes after the start
 * @param run    the run ID, only lower-case letters and digits
 */
public record JobMessageStart(int format, String run) {

	/** @return the bytes of the start, which are the first bytes of the job message */
	public byte[] toBytes() {
		throw new UnsupportedOperationException();
	}

	/**
	 * Reads the start only, also of a format that this version does not know. The result is not proven: only the signature
	 * shows that core made it.
	 *
	 * @param jobMessage the bytes of a job message, which can be damaged
	 * @return the start; nothing when the bytes do not start with a format number and a complete run ID
	 */
	public static Optional<JobMessageStart> readFrom(byte[] jobMessage) {
		throw new UnsupportedOperationException();
	}

}
