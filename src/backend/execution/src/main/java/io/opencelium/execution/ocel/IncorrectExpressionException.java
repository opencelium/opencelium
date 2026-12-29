package io.opencelium.execution.ocel;

final class IncorrectExpressionException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final ExpressionError error;

	private final int position;

	IncorrectExpressionException(ExpressionError error, int position) {
		// No stack trace, because an HTTP client can cause many of these errors. No message, because an expression can
		// hold a credential.
		super(null, null, false, false);
		this.error = error;
		this.position = position;
	}

	ExpressionResult.Incorrect result() {
		return new ExpressionResult.Incorrect(error, position);
	}

}
