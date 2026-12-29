package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.reference.WorkflowReference;

public final class PreparedScriptNode {

	private final String alias;

	private final String path;

	private final String code;

	private final Map<String, Object> inputs;

	private final CalculationLimits limits;

	PreparedScriptNode(String alias, String path, String code, Map<String, Object> inputs, CalculationLimits limits) {
		this.alias = alias;
		this.path = path;
		this.code = code;
		this.inputs = inputs;
		this.limits = limits;
	}

	public List<WorkflowReference> references() {
		return OpenValue.allIn(inputs).stream().flatMap(value -> value.references().stream()).toList();
	}

	String alias() {
		return alias;
	}

	String path() {
		return path;
	}

	String code() {
		return code;
	}

	Map<String, Object> inputs() {
		return inputs;
	}

	CalculationLimits limits() {
		return limits;
	}

	/** Without the code and the inputs: they can hold data of an OpenCelium user. */
	@Override
	public String toString() {
		return "PreparedScriptNode[alias=" + alias + ", path=" + path + "]";
	}

}
