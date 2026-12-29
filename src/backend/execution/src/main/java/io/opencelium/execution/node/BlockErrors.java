package io.opencelium.execution.node;

import java.util.List;
import java.util.function.Consumer;

import io.opencelium.execution.ocel.CalculationResult;

public final class BlockErrors {

	/// The 2 fields have no pointer: the caller gives the path of the expression itself, and not the one of its node.
	private static final NodeField CONDITION = new NodeField("", "condition");

	private static final NodeField ITEMS = new NodeField("", "field items");

	private BlockErrors() {
	}

	public static NodeError conditionWithoutResult(String alias, String path,
			CalculationResult.Failed<Boolean> failed) {
		return withoutResult(alias, path, CONDITION, failed);
	}

	public static NodeError itemsWithoutResult(String alias, String path, CalculationResult.Failed<List<?>> failed) {
		return withoutResult(alias, path, ITEMS, failed);
	}

	/// Refused, because the branch that the run takes would show a part of the secret.
	public static NodeError secretInACondition(String alias, String path, int position) {
		return withASecret(alias, path, CONDITION, position);
	}

	/// Refused, because the number of the rounds would show a part of the secret.
	public static NodeError secretInTheItems(String alias, String path, int position) {
		return withASecret(alias, path, ITEMS, position);
	}

	private static NodeError withoutResult(String alias, String path, NodeField field,
			CalculationResult.Failed<?> failed) {
		return errorOf(alias, path, errors -> errors.incorrectExpression(field, RunFill.Outcome.Failed.of(failed)));
	}

	private static NodeError withASecret(String alias, String path, NodeField field, int position) {
		return errorOf(alias, path, errors -> errors.secretAtAnotherPlace(field, position));
	}

	private static NodeError errorOf(String alias, String path, Consumer<NodeErrors> mistake) {
		NodeErrors errors = new NodeErrors(alias, path, List.of());
		mistake.accept(errors);
		return errors.list().getFirst();
	}

}
