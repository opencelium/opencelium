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
 * The default handler of Spring logs the refused value, which can be a code or a password. The first order, so that no
 * other advice handles these exceptions before it.
 */
@RestControllerAdvice(assignableTypes = TotpController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
final class TotpBodyAdvice {

	private static final String BAD_BODY = "the body is not valid";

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
