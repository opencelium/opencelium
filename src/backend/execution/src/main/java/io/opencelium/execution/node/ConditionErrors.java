package io.opencelium.execution.node;

import java.util.List;
import java.util.function.Consumer;

import io.opencelium.execution.ocel.CalculationResult;

public final class ConditionErrors {

	/** Without a pointer: the caller gives the path of the condition itself, and not the one of the IF. */
	private static final NodeField CONDITION = new NodeField("", "condition");

	private ConditionErrors() {
	}

	public static NodeError withoutResult(String alias, String path, CalculationResult.Failed<Boolean> failed) {
		return errorOf(alias, path,
				errors -> errors.incorrectExpression(CONDITION, RunFill.Outcome.Failed.of(failed)));
	}

	/** Refused, because the branch that the run takes would show a part of the secret. */
	public static NodeError withASecret(String alias, String path, int position) {
		return errorOf(alias, path, errors -> errors.secretAtAnotherPlace(CONDITION, position));
	}

	private static NodeError errorOf(String alias, String path, Consumer<NodeErrors> mistake) {
		NodeErrors errors = new NodeErrors(alias, path, List.of());
		mistake.accept(errors);
		return errors.list().getFirst();
	}

}
