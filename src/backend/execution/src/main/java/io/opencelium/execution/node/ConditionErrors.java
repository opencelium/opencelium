package io.opencelium.execution.node;

import java.util.List;
import java.util.function.Consumer;

import io.opencelium.execution.ocel.CalculationResult;

/**
 * Makes the errors of an expression that is the condition of an IF. An IF sends no request, so it is no node of
 * {@link NodeAction}. But the same mistake in an expression has the same code and the same message in a condition and in a
 * field of a request.
 */
public final class ConditionErrors {

	/** The caller gives the path of the condition itself, so the field adds nothing to it. */
	private static final NodeField CONDITION = new NodeField("", "condition");

	private ConditionErrors() {
	}

	/**
	 * @param alias  the alias of the IF
	 * @param path   the JSON Pointer of the condition in the workflow
	 * @param failed the error of the calculation of the condition
	 * @return the error at the condition
	 */
	public static NodeError withoutResult(String alias, String path, CalculationResult.Failed<Boolean> failed) {
		return errorOf(alias, path,
				errors -> errors.incorrectExpression(CONDITION, RunFill.Outcome.Failed.of(failed)));
	}

	/**
	 * The condition names a secret global variable. The branch of the IF would show a part of the secret.
	 *
	 * @param alias    the alias of the IF
	 * @param path     the JSON Pointer of the condition in the workflow
	 * @param position the index of the reference to the secret in the text of the condition
	 * @return the error at the condition
	 */
	public static NodeError withASecret(String alias, String path, int position) {
		return errorOf(alias, path, errors -> errors.secretAtAnotherPlace(CONDITION, position));
	}

	private static NodeError errorOf(String alias, String path, Consumer<NodeErrors> mistake) {
		NodeErrors errors = new NodeErrors(alias, path, List.of());
		mistake.accept(errors);
		return errors.list().getFirst();
	}

}
