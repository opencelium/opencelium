package io.opencelium.core.invoker.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

/**
 * The body of the delete of a list of invokers: 1 JSON object with the only field {@code keys}, a list with 1 to 100
 * texts, the invoker keys. Any other body is no delete request. The constructor refuses a list without an invoker key
 * and a list with more than 100 invoker keys with an {@link IllegalArgumentException}, so that code that makes a
 * request has the same limits as the reader.
 *
 * @param keys the invoker keys of the body
 */
record DeleteRequest(List<String> keys) {

	/**
	 * The largest body that the reader reads. A body of 100 invoker keys is far smaller, and the limit keeps a body of
	 * any length from filling the memory.
	 */
	static final int MAX_BODY_BYTES = 16 * 1024;

	/**
	 * @param body the body of the request
	 * @return the delete request; nothing when the body is no delete request, also when it is longer than
	 *         {@value #MAX_BODY_BYTES} bytes
	 * @throws IOException when the stream cannot be read
	 */
	static Optional<DeleteRequest> read(InputStream body) throws IOException {
		throw new UnsupportedOperationException();
	}

}
