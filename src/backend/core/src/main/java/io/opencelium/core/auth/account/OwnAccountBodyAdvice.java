package io.opencelium.core.auth.account;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.HandlerMapping;

import io.opencelium.core.auth.AuthError;

/**
 * The default handler of Spring logs the refused value, which can be a password. The first order, so that no other
 * advice handles these exceptions before it.
 */
@RestControllerAdvice(assignableTypes = OwnAccountController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
final class OwnAccountBodyAdvice {

	private static final String BAD_BODY = "the body is not valid";

	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody(HttpServletRequest request) {
		String path = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
		if (OwnAccountController.PASSWORD_PATH.equals(path)) {
			return OwnAccountRefusals.refuse(OwnAccountController.PASSWORD_PATH, AuthError.BAD_OWN_PASSWORD_REQUEST,
					BAD_BODY);
		}
		return OwnAccountRefusals.refuse(OwnAccountController.EMAIL_PATH, AuthError.BAD_OWN_EMAIL_REQUEST, BAD_BODY);
	}

}
