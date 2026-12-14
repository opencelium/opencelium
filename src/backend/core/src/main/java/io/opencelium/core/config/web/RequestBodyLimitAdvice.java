package io.opencelium.core.config.web;

import java.io.IOException;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import io.opencelium.core.config.LimitedBody;

/**
 * Limits the request body that a message converter reads for an endpoint of any feature to
 * {@value #MAX_BODY_BYTES} bytes. It is a safety net, so that no new endpoint with a {@code @RequestBody} reads a body
 * of any size: an endpoint whose body is smaller has a lower limit of its own, and both limits apply.
 * {@link LimitedBody} gives the details of a refusal.
 * <p>
 * The limit is small, because a JSON body takes many times its size in memory as objects: a body of many empty JSON
 * objects is 1 map for each 3 bytes. No endpoint takes a larger body through a message converter: an endpoint with a
 * larger body, for example an invoker file or a multipart upload, reads it itself with its own limit. An endpoint that
 * must take a larger body through a message converter must raise this limit and accept the memory that it costs.
 * <p>
 * It limits only the bodies of requests. A message converter that reads a response, for example the response of an
 * API in a workflow, has no such limit.
 */
@ControllerAdvice
final class RequestBodyLimitAdvice extends RequestBodyAdviceAdapter {

	/** The largest body in bytes that a message converter reads: 1 MB. */
	static final int MAX_BODY_BYTES = 1_048_576;

	/** Each body that a message converter reads, whatever its type and its converter. */
	@Override
	public boolean supports(MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) {
		return true;
	}

	/** @throws IOException when the header {@code Content-Length} is above the limit */
	@Override
	public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
		return LimitedBody.of(message, MAX_BODY_BYTES);
	}

}
