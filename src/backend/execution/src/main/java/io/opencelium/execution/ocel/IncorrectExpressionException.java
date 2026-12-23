package io.opencelium.execution.ocel;

/**
 * Ends the read of an expression at its first error. It stays in this package: the reader gives the error as a result.
 * An HTTP client can cause many of these exceptions, and an expression can hold a credential. So the exception has no
 * stack trace, no cause and no message.
 */
final class IncorrectExpressionException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final ExpressionError error;

	private final int position;

	/**
	 * @param error    the kind of the error
	 * @param position the place of the error, as {@link ExpressionResult.Incorrect} describes it
	 */
	IncorrectExpressionException(ExpressionError error, int position) {
		super(null, null, false, false);
		this.error = error;
		this.position = position;
	}

	ExpressionResult.Incorrect result() {
		return new ExpressionResult.Incorrect(error, position);
	}

}
