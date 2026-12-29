package io.opencelium.core.auth;

import org.springframework.http.ProblemDetail;

/**
 * A checked exception, because some controllers answer each {@link RuntimeException} with the error of a failed
 * operation.
 */
final class UserLineBusyException extends Exception {

	private final ProblemDetail problem;

	UserLineBusyException(ProblemDetail problem) {
		super("The request got no place in the line.");
		this.problem = problem;
	}

	ProblemDetail problem() {
		return problem;
	}

}
