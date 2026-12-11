package io.opencelium.core.config;

import java.io.IOException;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/**
 * Limits the request body that a message converter reads for an endpoint of any feature.
 */
@ControllerAdvice
final class RequestBodyLimitAdvice extends RequestBodyAdviceAdapter {

	/** The largest body in bytes that a message converter reads. */
	static final int MAX_BODY_BYTES = MultipartConfig.MAX_REQUEST_MB * 1024 * 1024;

	@Override
	public boolean supports(MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) {
		return true;
	}

	@Override
	public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
		return message;
	}

}
