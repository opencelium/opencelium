package io.opencelium.execution.request;

import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;

interface BodyWriter {

	RequestBody write(Body body, UnaryOperator<String> fill, RequestText text);

}
