package io.opencelium.execution.node;

import java.util.List;

public record IncorrectNode(List<NodeError> errors) implements NodePreparationResult, NodeFillResult, NodeResult,
		ScriptNodeResult, ConditionScriptResult {

	public IncorrectNode {
		errors = List.copyOf(errors);
	}

}
