package io.opencelium.execution.node;

import java.util.List;

/**
 * A node with 1 or more errors. The engine sends no request for it, a script node has no result, and an IF selects no
 * branch.
 *
 * @param errors 1 error for each incorrect field, 100 or less, in the order {@code connector}, {@code method},
 *               {@code url}, {@code contentType}, {@code path}, {@code query}, {@code header} and {@code body}. For an
 *               operation with a pagination, the error of the field with the start value comes directly after
 *               {@code url}. The error for a request that is too large is the last one, because the fields after it are
 *               not examined. A field with a script can have the error of each incorrect input of this script. A script
 *               node, and an IF whose condition is a script, has the errors of its inputs in their order, or only the
 *               error of its script.
 */
public record IncorrectNode(List<NodeError> errors) implements NodePreparationResult, NodeFillResult, NodeResult,
		ScriptNodeResult, ConditionScriptResult {

	/** Copies the errors, so that the result does not change after its constructor. */
	public IncorrectNode {
		errors = List.copyOf(errors);
	}

}
