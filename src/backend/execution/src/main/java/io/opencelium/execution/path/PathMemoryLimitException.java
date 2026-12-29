package io.opencelium.execution.path;

final class PathMemoryLimitException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	PathMemoryLimitException() {
		super("The evaluation of a path reached its memory limit.", null, false, false);
	}

}
