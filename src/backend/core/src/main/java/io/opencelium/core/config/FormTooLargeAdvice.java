package io.opencelium.core.config;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a request whose form body the servlet container refused to read.
 */
@RestControllerAdvice
final class FormTooLargeAdvice {

	@ExceptionHandler(InvalidParameterException.class)
	ResponseEntity<ProblemDetail> refuse(InvalidParameterException refusal) {
		throw refusal;
	}

}
