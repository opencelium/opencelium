package io.opencelium.execution.path;

public final class PathTimeLimitException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	PathTimeLimitException() {
		super("The time limit ended during the evaluation of an error condition.", null, false, false);
	}

}
