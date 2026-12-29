package io.opencelium.execution.request;

import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;

final class TextBodyWriter implements BodyWriter {

	@Override
	public RequestBody write(Body body, UnaryOperator<String> fill, RequestText text) {
		return new RequestBody(body.contentType(), "");
	}

}
