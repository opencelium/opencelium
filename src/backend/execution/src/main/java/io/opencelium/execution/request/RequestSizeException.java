package io.opencelium.execution.request;

public final class RequestSizeException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	RequestSizeException() {
		super("The request is larger than its limit.");
	}

}
