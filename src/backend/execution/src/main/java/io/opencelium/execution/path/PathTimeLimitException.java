package io.opencelium.execution.path;

/**
 * The time limit of a request ended during the evaluation of an error condition. The message is fixed, and the
 * exception has no cause and no stack trace, so it holds no part of the body, a header or a path.
 */
public final class PathTimeLimitException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	PathTimeLimitException() {
		super("The time limit ended during the evaluation of an error condition.", null, false, false);
	}

}
