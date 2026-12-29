package io.opencelium.core.auth;

import java.io.IOException;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import io.opencelium.core.config.LimitedBody;

/**
 * The JSON reader builds a value before the check of its length, so {@link AuthError#MAX_LENGTH} alone does not keep a
 * large body out of the memory.
 */
@ControllerAdvice(basePackageClasses = BodyLimitAdvice.class)
final class BodyLimitAdvice extends RequestBodyAdviceAdapter {

	@Override
	public boolean supports(MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) {
		return true;
	}

	@Override
	public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
		return LimitedBody.of(message, AuthError.MAX_BODY_BYTES);
	}

}
