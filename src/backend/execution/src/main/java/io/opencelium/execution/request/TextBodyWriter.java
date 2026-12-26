package io.opencelium.execution.request;

import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;

/**
 * Writes the body of a text or binary media type. Such a body has no fields, so the text is empty and the request has
 * the media type of the body as its content type.
 */
final class TextBodyWriter implements BodyWriter {

	@Override
	public RequestBody write(Body body, UnaryOperator<String> fill, RequestText text) {
		return new RequestBody(body.contentType(), "");
	}

}
