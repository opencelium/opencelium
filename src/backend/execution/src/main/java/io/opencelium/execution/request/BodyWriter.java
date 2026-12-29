package io.opencelium.execution.request;

import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;

/**
 * Writes the body of a request for 1 body kind of the invoker format. {@link RequestBody} selects the writer by the
 * media type of the body, so a new body kind is a new writer.
 */
interface BodyWriter {

	RequestBody write(Body body, UnaryOperator<String> fill, RequestText text);

}
