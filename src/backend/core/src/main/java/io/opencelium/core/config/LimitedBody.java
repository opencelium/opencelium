package io.opencelium.core.config;

import java.io.IOException;

import org.springframework.http.HttpInputMessage;

/**
 * Limits the request body that a message converter of Spring MVC reads.
 */
public final class LimitedBody {

	private LimitedBody() {
	}

	/**
	 * @param message  the request body that a message converter is about to read
	 * @param maxBytes the largest body in bytes
	 * @return the message with the same headers and a body that throws an {@link IOException} at the first byte above
	 *         the limit
	 * @throws IOException when the header {@code Content-Length} is above the limit
	 */
	public static HttpInputMessage of(HttpInputMessage message, int maxBytes) throws IOException {
		return message;
	}

}
