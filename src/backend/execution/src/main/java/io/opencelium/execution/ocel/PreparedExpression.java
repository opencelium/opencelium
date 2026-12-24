package io.opencelium.execution.ocel;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;

/**
 * An expression of a node in the form that each calculation uses: its tree, and each of its references after the read of
 * its form. The engine prepares an expression 1 time for a run, and all rounds of a LOOP use the result at the same time,
 * so it does not change. A text of a node can be a credential, so the text form shows no part of the expression.
 */
public final class PreparedExpression {

	private PreparedExpression() {
	}

	/**
	 * Prepares 1 expression. It asks for no value of a run.
	 *
	 * @param text the full text of 1 expression, also a text that is not correct
	 * @return the prepared expression, or its first error
	 * @throws IllegalArgumentException when the expression is correct, but {@link Calculation} does not have one of its
	 *                                  operators or functions, at each depth. The message names this operator or
	 *                                  function, and it shows no quoted text of the expression.
	 */
	public static PreparationResult prepare(String text) {
		throw new UnsupportedOperationException();
	}

	/**
	 * @return each reference of the expression in the order of the text, also a reference that a calculation does not
	 *         read. A placeholder and the characters of a quoted text are no reference.
	 */
	public List<WorkflowReference> references() {
		throw new UnsupportedOperationException();
	}

}
