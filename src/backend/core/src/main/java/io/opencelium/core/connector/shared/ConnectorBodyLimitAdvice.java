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
 * Limits the request body that an endpoint of the connectors reads to {@value #MAX_BODY_BYTES} bytes (256 KB). The
 * JSON reader builds each value before any check of the body, so without this limit 1 request could make core read a
 * large body into memory. It applies to each endpoint in the package of the connectors and in its sub-packages.
 * {@link LimitedBody} gives the details of a refusal; {@link ConnectorBodyRefusalAdvice} answers it.
 * <p>
 * The class also names the fixed limit of the number of connector keys in the body of a delete of a list, because
 * the error response and the endpoint, which are in different parts, must state the same number.
 */
@ControllerAdvice(basePackages = "io.opencelium.core.connector")
public final class ConnectorBodyLimitAdvice extends RequestBodyAdviceAdapter {

	/** The largest body in bytes: 256 KB. */
	public static final int MAX_BODY_BYTES = 256 * 1024;

	/** The largest number of connector keys in the body of a delete of a list. */
	public static final int MAX_DELETE_KEYS = 100;

	/** Each body that an endpoint of the connectors reads, whatever its type and its converter. */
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
