package io.opencelium.execution.request;

/**
 * A request has a method, a header name or a header value that no request can have, for example a line break from the value
 * of an item. The message shows no part of the request, because a header value can be a credential.
 */
public final class IncorrectRequestException extends IllegalStateException {

	private static final long serialVersionUID = 1L;

	IncorrectRequestException(String message) {
		super(message);
	}

}
