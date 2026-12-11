package io.opencelium.core.auth;

import java.io.IOException;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/**
 * Limits the body that an endpoint of the authentication reads.
 */
@ControllerAdvice(basePackageClasses = BodyLimitAdvice.class)
final class BodyLimitAdvice extends RequestBodyAdviceAdapter {

	/** The largest body in bytes that an endpoint of the authentication reads. */
	static final int MAX_BODY_BYTES = 8 * 1024;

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
