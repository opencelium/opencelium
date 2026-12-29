package io.opencelium.core.connector.shared;

import java.io.IOException;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import io.opencelium.core.config.LimitedBody;

/**
 * The JSON reader builds each value before a check of the body, and the objects need many times the memory of the text.
 * So this limit is lower than the one for all features.
 */
@ControllerAdvice(basePackages = "io.opencelium.core.connector")
public final class ConnectorBodyLimitAdvice extends RequestBodyAdviceAdapter {

	public static final int MAX_BODY_BYTES = 256 * 1024;

	public static final int MAX_DELETE_KEYS = 100;

	/** Also for the delete of a list, which reads its body as bytes and does not examine the size itself. */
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
