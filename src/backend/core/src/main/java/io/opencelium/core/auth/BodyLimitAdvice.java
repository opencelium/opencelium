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
 * Limits the request body that an endpoint of the authentication reads to {@value AuthError#MAX_BODY_BYTES} bytes,
 * also an endpoint that needs a session JWT or a login code. Each such body holds at most a few values of
 * {@value AuthError#MAX_LENGTH} characters, but the JSON reader builds each value before the check of its length, so
 * without this limit 1 request could make core read a large body into memory. {@link LimitedBody} gives the details
 * of a refusal.
 * <p>
 * A refusal is a body that the endpoint cannot read, so the endpoint answers with its own error of a body that is not
 * valid and its own log line. An endpoint without a session JWT refuses a large body earlier, in the security chain,
 * with {@link AuthError#BODY_TOO_LARGE}. A form body above the limit never reaches this advice: the servlet container
 * refuses it with 413 and {@code body-too-large}.
 */
@ControllerAdvice(basePackageClasses = BodyLimitAdvice.class)
final class BodyLimitAdvice extends RequestBodyAdviceAdapter {

	/** Each body that an endpoint of the authentication reads, whatever its type and its converter. */
	@Override
	public boolean supports(MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) {
		return true;
	}

	/** @throws IOException when the header {@code Content-Length} is above the limit */
	@Override
	public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter, Type targetType,
			Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
		return LimitedBody.of(message, AuthError.MAX_BODY_BYTES);
	}

}
