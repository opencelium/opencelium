package io.opencelium.execution.ocel;

/**
 * Reads an expression of a workflow, for example <code>{#loop_1.item.$.state} == 'open'</code>. The check of a workflow
 * and a run read each expression here, so the 2 always agree about the meaning of an expression.
 * <p>
 * An expression comes from the request of an HTTP client. The reader examines each reference only for its end, because
 * the reader of a reference examines the form.
 */
public final class ExpressionReader {

	private ExpressionReader() {
	}

	/**
	 * @param text the full text of 1 expression, also a text that is not correct
	 * @return the tree of the expression, or its first error
	 */
	public static ExpressionResult read(String text) {
		throw new UnsupportedOperationException();
	}

}
