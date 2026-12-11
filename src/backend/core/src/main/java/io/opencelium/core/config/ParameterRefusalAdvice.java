package io.opencelium.core.config;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a request whose body the servlet container refused to read because the body is too large, for example a
 * form body above the limit of {@link FormContentConfig}. Spring MVC asks the container for the form fields of a form
 * body before it gives the body to the JSON reader, and the container then throws. Without this handler the exception
 * leaves Spring MVC, and the container writes an error log line with its stack trace for each such request.
 * <p>
 * The answer is the status code 413 with the error {@code body-too-large} and a fixed text, and 1 log line without
 * the stack trace. Each other refusal of the container to read the parameters, for example too many of them, goes on
 * to the default handling as before.
 */
@RestControllerAdvice
final class ParameterRefusalAdvice {

	private static final Log log = LogFactory.getLog(ParameterRefusalAdvice.class);

	private static final String CODE = "body-too-large";

	private static final String DETAIL = "The body of the request is too large.";

	/**
	 * @throws InvalidParameterException the refusal itself when its reason is not a body that is too large
	 */
	@ExceptionHandler(InvalidParameterException.class)
	ResponseEntity<ProblemDetail> refuse(InvalidParameterException refusal) {
		if (refusal.getErrorCode() != HttpStatus.CONTENT_TOO_LARGE.value()) {
			throw refusal;
		}
		log.info("A request was refused with the code " + CODE + ": the servlet container did not read its body,"
				+ " because the body is too large.");
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONTENT_TOO_LARGE, DETAIL);
		problem.setProperty("code", CODE);
		return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(problem);
	}

}
