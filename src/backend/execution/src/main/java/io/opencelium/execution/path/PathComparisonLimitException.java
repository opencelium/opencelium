package io.opencelium.execution.path;

final class PathComparisonLimitException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	PathComparisonLimitException() {
		super("The evaluation of a path reached a limit of the values that it compares.", null, false, false);
	}

}
