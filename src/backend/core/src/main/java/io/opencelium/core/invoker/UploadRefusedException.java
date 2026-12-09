package io.opencelium.core.invoker;

/**
 * An upload that core refuses as a whole, because the request breaks a limit or has the wrong form. Core keeps no
 * invoker of it. The error is the response to the request. The text of the exception is the name of the error and holds
 * no value of the request.
 */
final class UploadRefusedException extends RuntimeException {

	private final InvokerError error;

	UploadRefusedException(InvokerError error) {
		super(error.name());
		this.error = error;
	}

	/** @return the error that gives the response to the request */
	InvokerError error() {
		return error;
	}

}
