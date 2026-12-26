package io.opencelium.execution.request;

/** A request is larger than the largest request of its caller. The message shows no part of the request. */
public final class RequestSizeException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	RequestSizeException() {
		super("The request is larger than its limit.");
	}

}
