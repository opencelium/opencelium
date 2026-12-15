package io.opencelium.core.connector.edit;

import java.util.List;
import java.util.Optional;

/**
 * The body of the delete of a list of connectors: 1 JSON object with the only field {@code keys}, a list with 1 to 100
 * texts, the connector keys.
 *
 * @param keys the connector keys in the order of the body; 1 key can stand there 2 times
 */
record DeleteRequest(List<String> keys) {

	/**
	 * @param body the body of the request
	 * @return the delete request; nothing when the body is no delete request
	 */
	static Optional<DeleteRequest> read(byte[] body) {
		throw new UnsupportedOperationException("The read of a delete request is not implemented yet.");
	}

}
