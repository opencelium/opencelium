package io.opencelium.execution.request;

import java.util.function.Function;

import io.opencelium.common.invoker.Body;

/**
 * Writes the body of a request for 1 body kind of the invoker format. {@link RequestBody} selects the writer by the
 * media type of the body, so a new body kind is a new writer.
 */
interface BodyWriter {

	/**
	 * @param body      the shape of the body of a request, with a media type of the kind of the writer
	 * @param itemValue gives the text for the item name of a placeholder; it must not give {@code null}
	 * @return the body of the request
	 * @throws IllegalArgumentException when a default value has an incorrect placeholder; the message holds no part of
	 *                                  the text
	 */
	RequestBody write(Body body, Function<String, String> itemValue);

}
