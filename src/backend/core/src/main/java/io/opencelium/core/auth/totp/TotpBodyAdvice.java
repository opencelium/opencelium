package io.opencelium.core.auth.totp;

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
 * Refuses a body of a TOTP endpoint that is not JSON, also a form, a JSON body above
 * {@value AuthError#MAX_BODY_BYTES} bytes, or a body that lacks a value or that has a value longer than
 * {@value AuthError#MAX_LENGTH} characters. The default handler of Spring would log the refused value, a code or a
 * password, so this one logs none. It applies only to {@link TotpController}.
 * <p>
 * It has the first order, so no other advice, for example the problem-details handler of Spring Boot, handles these
 * exceptions before it. A handler in the controller itself would have the same priority.
 */
@RestControllerAdvice(assignableTypes = TotpController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
final class TotpBodyAdvice {

	private static final String BAD_BODY = "the body is not valid";

	/**
	 * The path is the pattern that Spring matched, so it is 1 of the paths of {@link TotpController}. The setup has no
	 * body, so each other path is the confirmation.
	 */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody(HttpServletRequest request) {
		String path = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
		return switch (path) {
			case TotpController.LOGIN_PATH ->
				TotpRefusals.refuse(TotpController.LOGIN_PATH, AuthError.BAD_TOTP_LOGIN_REQUEST, BAD_BODY);
			case TotpController.DISABLE_PATH ->
				TotpRefusals.refuse(TotpController.DISABLE_PATH, AuthError.BAD_DISABLE_REQUEST, BAD_BODY);
			default -> TotpRefusals.refuse(TotpController.CONFIRM_PATH, AuthError.BAD_TOTP_REQUEST, BAD_BODY);
		};
	}

}
