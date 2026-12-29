package io.opencelium.core.invoker.shared;

public final class UploadRefusedException extends RuntimeException {

	private final InvokerError error;

	public UploadRefusedException(InvokerError error) {
		super(error.name());
		this.error = error;
	}

	public InvokerError error() {
		return error;
	}

}
