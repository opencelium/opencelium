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
 * Refuses a body of an endpoint of the own account that is not JSON, also a form, a JSON body above
 * {@value AuthError#MAX_BODY_BYTES} bytes, or a body that lacks a value or that has a password longer than
 * {@value AuthError#MAX_LENGTH} characters. The default handler of Spring would log the refused value, a password or an
 * email, so this one logs none. It applies only to {@link OwnAccountController}.
 * <p>
 * It has the first order, so no other advice, for example the problem-details handler of Spring Boot, handles these
 * exceptions before it. A handler in the controller itself would have the same priority.
 */
@RestControllerAdvice(assignableTypes = OwnAccountController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
final class OwnAccountBodyAdvice {

	private static final String BAD_BODY = "the body is not valid";

	/**
	 * The path is the pattern that Spring matched, so it is 1 of the paths of {@link OwnAccountController}. The change
	 * of the password is 1 path, so each other path is the change of the email.
	 */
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
