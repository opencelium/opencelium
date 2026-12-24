package io.opencelium.execution.path;

/**
 * A value of the response is above a limit of {@link ComparedValues}, so the evaluation of the path stopped before the
 * comparison. The message is fixed, and the exception has no cause and no stack trace, so it holds no part of the
 * response. It stays in this package: a request operation reads it as a failed evaluation, which gives no result, and
 * the caller of the value of a run gets {@link PathValue.AboveLimit}.
 */
final class PathComparisonLimitException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	PathComparisonLimitException() {
		super("The evaluation of a path reached a limit of the values that it compares.", null, false, false);
	}

}
