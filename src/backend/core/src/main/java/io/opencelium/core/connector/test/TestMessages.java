package io.opencelium.core.connector.test;

import io.opencelium.execution.authentication.SentRequest;

/**
 * The fixed message of each reason of a failed request of a connector test, in English. A message tells the OpenCelium
 * user what to examine, and it names only the name of the request or its ID, the status code, the time limit of the
 * connector, the host of the request, the paths of the step references or of the error conditions, and the names of the
 * items that the request uses. It holds no value, no header and no body.
 */
final class TestMessages {

	private TestMessages() {
	}

	/**
	 * @param request        a request of the test, with the facts that the message can name
	 * @param timeoutSeconds the time limit of the connector in seconds
	 * @return the message of the reason of the request; {@code null} for a successful request and for a kept step
	 */
	static String of(SentRequest request, int timeoutSeconds) {
		throw new UnsupportedOperationException();
	}

}
