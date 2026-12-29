package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.reference.WorkflowReference;

public final class PreparedConditionScript {

	private final String alias;

	private final String path;

	private final OpenValue.OfScript script;

	private final CalculationLimits limits;

	PreparedConditionScript(String alias, String path, OpenValue.OfScript script, CalculationLimits limits) {
		this.alias = alias;
		this.path = path;
		this.script = script;
		this.limits = limits;
	}

	public List<WorkflowReference> references() {
		return script.references();
	}

	String alias() {
		return alias;
	}

	String path() {
		return path;
	}

	OpenValue.OfScript script() {
		return script;
	}

	CalculationLimits limits() {
		return limits;
	}

	/** Without the code and the inputs: they can hold data of an OpenCelium user. */
	@Override
	public String toString() {
		return "PreparedConditionScript[alias=" + alias + ", path=" + path + "]";
	}

}
