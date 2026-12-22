package io.opencelium.core.variables.shared;

import java.util.Optional;

/** Reads the JSON body of a request to a global variable. */
public final class BodyReader {

	private BodyReader() {
	}

	/**
	 * Reads a body strictly: a key that occurs 2 times in 1 JSON object refuses the full body, at each depth, because a
	 * reader that keeps only the last value loses a part of a value without a message.
	 *
	 * @param body the bytes of the body of a request
	 * @return the body; nothing when the bytes are not exactly 1 JSON object, or when an object in it repeats a key
	 */
	public static Optional<GlobalVariableBody> read(byte[] body) {
		throw new UnsupportedOperationException();
	}

}
