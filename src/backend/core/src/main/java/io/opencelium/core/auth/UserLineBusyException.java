package io.opencelium.core.auth;

import org.springframework.http.ProblemDetail;

/**
 * Core still handles another request of the same OpenCelium user in the line, and the place of the user did not get free in
 * time. The endpoint did not run, so the same request can succeed later.
 * <p>
 * It is a checked exception, because some endpoints answer each {@link RuntimeException} with the error of a failed
 * operation.
 */
final class UserLineBusyException extends Exception {

	private final ProblemDetail problem;

	/** @param problem the body of the response */
	UserLineBusyException(ProblemDetail problem) {
		super("The place of the OpenCelium user in the line did not get free in time.");
		this.problem = problem;
	}

	ProblemDetail problem() {
		return problem;
	}

}
