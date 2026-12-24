package io.opencelium.execution.path;

/**
 * The JSON text of a value that a path reads as a body is larger than a body can be, so its writer stopped before the
 * end of the text. The message is fixed, and the exception has no cause and no stack trace, so it holds no part of the
 * value. It stays in this package: the caller of the value of a run gets {@link PathValue.AboveLimit}.
 */
final class PathSizeLimitException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	PathSizeLimitException() {
		super("The JSON text of a value reached the size limit of a body.", null, false, false);
	}

}
