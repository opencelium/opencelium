package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;

public final class PreparedConditionScript {

	private final BlockScript condition;

	PreparedConditionScript(BlockScript condition) {
		this.condition = condition;
	}

	public List<WorkflowReference> references() {
		return condition.references();
	}

	BlockScript condition() {
		return condition;
	}

	/** Without the code and the inputs: they can hold data of an OpenCelium user. */
	@Override
	public String toString() {
		return "PreparedConditionScript[alias=" + condition.alias() + ", path=" + condition.path() + "]";
	}

}
