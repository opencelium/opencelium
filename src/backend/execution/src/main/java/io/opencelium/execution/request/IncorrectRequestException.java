package io.opencelium.execution.request;

/** The message must show no part of the request: a header value can be a credential. */
public final class IncorrectRequestException extends IllegalStateException {

	private static final long serialVersionUID = 1L;

	IncorrectRequestException(String message) {
		super(message);
	}

}
