package io.opencelium.execution.request;

import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;

/**
 * Writes the body of a request for 1 body kind of the invoker format. {@link RequestBody} selects the writer by the
 * media type of the body, so a new body kind is a new writer.
 */
interface BodyWriter {

	/**
	 * @param body      the shape of the body of a request, with a media type of the kind of the writer
	 * @param fill      gives a text of the invoker with the value of each placeholder
	 * @param text      gets each part of the body
	 * @return the body of the request
	 * @throws RequestSizeException     when the request is too large with a part of the body
	 * @throws IllegalArgumentException when a default value has an incorrect placeholder; the message holds no part of
	 *                                  the text
	 */
	RequestBody write(Body body, UnaryOperator<String> fill, RequestText text);

}
