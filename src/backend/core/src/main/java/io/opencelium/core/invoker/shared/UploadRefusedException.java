package io.opencelium.core.invoker.shared;

/**
 * An upload that core refuses as a whole, because the request breaks a limit or has the wrong form, or because other
 * uploads with the same invoker name keep a file from getting its name. The error is the response to the request.
 * Core keeps no invoker of an upload that breaks a limit or has the wrong form. After the error
 * {@link InvokerError#INVOKER_NAME_CONFLICT}, the invokers of the files before the file stay. The text of the exception
 * is the name of the error and holds no value of the request.
 */
public final class UploadRefusedException extends RuntimeException {

	private final InvokerError error;

	public UploadRefusedException(InvokerError error) {
		super(error.name());
		this.error = error;
	}

	/** @return the error that gives the response to the request */
	public InvokerError error() {
		return error;
	}

}
