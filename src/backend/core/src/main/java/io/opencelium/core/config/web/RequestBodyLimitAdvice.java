package io.opencelium.core.config.web;

import java.io.IOException;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import io.opencelium.core.config.LimitedBody;

@ControllerAdvice
final class RequestBodyLimitAdvice extends RequestBodyAdviceAdapter {

	/**
	 * Small, because a JSON body takes many times its size in memory: many empty JSON objects give 1 map for each 3
	 * bytes. An endpoint with a larger body reads it itself, with its own limit.
	 */
	static final int MAX_BODY_BYTES = 1_048_576;

	@Override
	public boolean supports(MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) {
		return true;
	}

	@Override
	public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
		return LimitedBody.of(message, MAX_BODY_BYTES);
	}

}
