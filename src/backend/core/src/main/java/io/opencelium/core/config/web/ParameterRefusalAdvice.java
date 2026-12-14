package io.opencelium.core.config.web;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a request whose parameters or form body the servlet container refused to read, for each endpoint. The
 * container reads them when a caller asks for a request parameter, for example Spring MVC before it gives a form body
 * to the JSON reader, or for an endpoint parameter of the query string. It refuses a form body above the limit of
 * {@link FormContentConfig}, a value with a broken escape, and too many parameters.
 * <p>
 * The text of such a refusal can hold the name and the value of a parameter, for example the password of a form login,
 * and without this handler the container writes it to the log with a stack trace. So the response and the log line
 * hold a fixed text only:
 * <ul>
 * <li>A body that is too large gets the status code 413 and the error {@value #TOO_LARGE}.</li>
 * <li>Each other refusal gets 400 and the error {@value #BAD_REQUEST}.</li>
 * </ul>
 */
@RestControllerAdvice
final class ParameterRefusalAdvice {

	private static final Log log = LogFactory.getLog(ParameterRefusalAdvice.class);

	private static final String CODE_FIELD = "code";

	private static final String TOO_LARGE = "body-too-large";

	private static final String BAD_REQUEST = "bad-request";

	@ExceptionHandler(InvalidParameterException.class)
	ResponseEntity<ProblemDetail> refuse(InvalidParameterException refusal) {
		boolean tooLarge = refusal.getErrorCode() == HttpStatus.CONTENT_TOO_LARGE.value();
		HttpStatus status = tooLarge ? HttpStatus.CONTENT_TOO_LARGE : HttpStatus.BAD_REQUEST;
		String code = tooLarge ? TOO_LARGE : BAD_REQUEST;
		String reason = tooLarge ? "the body is too large" : "a parameter or the form body is not valid";
		log.info("A request was refused with the code " + code + ": the servlet container did not read its"
				+ " parameters, because " + reason + ".");
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status,
				tooLarge ? "The body of the request is too large." : "The parameters of the request are not valid.");
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
