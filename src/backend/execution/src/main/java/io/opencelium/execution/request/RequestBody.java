package io.opencelium.execution.request;

import java.util.Optional;
import java.util.function.Function;

import io.opencelium.common.invoker.Body;

/**
 * The body of a request of each body kind of the invoker format: JSON, also GraphQL, XML, form, multipart, and text or
 * binary. The text can hold a credential, so the text of the record shows only the content type.
 *
 * @param contentType the value of the header {@code Content-Type} of the request; a multipart body adds its boundary
 * @param text        the body
 */
record RequestBody(String contentType, String text) {

	/**
	 * @param body      the shape of the body of a request
	 * @param itemValue gives the text for the item name of a placeholder; it must not give {@code null}
	 * @return the body of the request; empty for a body with an incorrect media type
	 * @throws IllegalArgumentException when a default value has an incorrect placeholder; the message holds no part of
	 *                                  the text
	 */
	static Optional<RequestBody> of(Body body, Function<String, String> itemValue) {
		throw new UnsupportedOperationException();
	}

}
