package io.opencelium.execution.path;

final class PathSizeLimitException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	PathSizeLimitException() {
		super("The JSON text of a value reached the size limit of a body.", null, false, false);
	}

}
