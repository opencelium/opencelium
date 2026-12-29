package io.opencelium.core.auth;

import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
final class UserLineAdvice {

	@ExceptionHandler(UserLineBusyException.class)
	ResponseEntity<ProblemDetail> busy(UserLineBusyException refusal) {
		return ResponseEntity.of(refusal.problem()).build();
	}

}
