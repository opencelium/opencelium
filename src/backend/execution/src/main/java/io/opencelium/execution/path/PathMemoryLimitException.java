package io.opencelium.execution.path;

/**
 * The evaluation of 1 path allocated more memory than its limit, or the allocated memory cannot be measured. The
 * message is fixed, and the exception has no cause and no stack trace, so it holds no part of the response. It stays in
 * this package: the evaluation reads it as a failed evaluation, which gives no result.
 */
final class PathMemoryLimitException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	PathMemoryLimitException() {
		super("The evaluation of a path reached its memory limit.", null, false, false);
	}

}
