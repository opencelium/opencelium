package io.opencelium.core.connector.shared;

import java.io.IOException;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * The text of the JSON parser can quote a value of the body, for example a credential, and the default handler of
 * Spring writes it to the log. So the response and the log line here have a fixed text only.
 */
@RestControllerAdvice(basePackages = "io.opencelium.core.connector")
@Order(Ordered.HIGHEST_PRECEDENCE)
final class ConnectorBodyRefusalAdvice {

	private static final Log log = LogFactory.getLog(ConnectorBodyRefusalAdvice.class);

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ProblemDetail> refuseTheBody(HttpMessageNotReadableException refusal) {
		return refuse(readFailed(refusal) ? ConnectorError.BODY_TOO_LARGE : ConnectorError.INVALID_CONNECTOR_BODY);
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	ResponseEntity<ProblemDetail> refuseTheMediaType() {
		return refuse(ConnectorError.UNSUPPORTED_MEDIA_TYPE);
	}

	/** The size limit gives an {@link IOException}, and the JSON parser gives none for a text that it refuses. */
	private static boolean readFailed(Throwable refusal) {
		for (Throwable cause = refusal.getCause(); cause != null; cause = cause.getCause()) {
			if (cause instanceof IOException) {
				return true;
			}
		}
		return false;
	}

	private static ResponseEntity<ProblemDetail> refuse(ConnectorError error) {
		log.info("A request to a connector endpoint was refused with the code " + error.code()
				+ ": core could not read the body.");
		return error.response();
	}

}
