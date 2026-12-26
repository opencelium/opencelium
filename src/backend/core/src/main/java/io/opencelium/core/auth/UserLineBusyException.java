package io.opencelium.core.auth;

import org.springframework.http.ProblemDetail;

/**
 * Core still handles other requests of the line, and no place of the OpenCelium user got free in time, or the request is
 * above a limit of the line. The endpoint did not run, so the same request can succeed later.
 * <p>
 * It is a checked exception, because some endpoints answer each {@link RuntimeException} with the error of a failed
 * operation.
 */
final class UserLineBusyException extends Exception {

	private final ProblemDetail problem;

	/** @param problem the body of the response */
	UserLineBusyException(ProblemDetail problem) {
		super("The request got no place in the line.");
		this.problem = problem;
	}

	ProblemDetail problem() {
		return problem;
	}

}
