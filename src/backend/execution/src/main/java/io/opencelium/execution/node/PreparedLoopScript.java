package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.reference.WorkflowReference;

public final class PreparedLoopScript {

	private final BlockScript items;

	PreparedLoopScript(BlockScript items) {
		this.items = items;
	}

	public List<WorkflowReference> references() {
		return items.references();
	}

	BlockScript items() {
		return items;
	}

	/// Without the code and the inputs: they can hold data of an OpenCelium user.
	@Override
	public String toString() {
		return "PreparedLoopScript[alias=" + items.alias() + ", path=" + items.path() + "]";
	}

}
