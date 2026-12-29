package io.opencelium.execution.node;

import java.util.List;

public record IncorrectNode(List<NodeError> errors) implements NodePreparationResult, NodeFillResult, NodeResult,
		ScriptNodeResult, ConditionScriptResult, LoopScriptResult {

	public IncorrectNode {
		errors = List.copyOf(errors);
	}

}
