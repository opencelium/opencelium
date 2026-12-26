package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.reference.WorkflowReference;

/** A script node after its preparation, for each of its executions in a run. */
public final class PreparedScriptNode {

	private final String alias;

	private final String path;

	private final String code;

	private final Map<String, Object> inputs;

	private final CalculationLimits limits;

	/**
	 * Only {@link ScriptNodeAction#prepare} makes a prepared script node.
	 *
	 * @param alias  the alias of the node
	 * @param path   the JSON Pointer of the node in the workflow
	 * @param code   the code as the workflow holds it
	 * @param inputs the value of each input by its name, with an {@link OpenValue} for each value of the run
	 * @param limits the limits of the run for each expression, and for the text of each value
	 */
	PreparedScriptNode(String alias, String path, String code, Map<String, Object> inputs, CalculationLimits limits) {
		this.alias = alias;
		this.path = path;
		this.code = code;
		this.inputs = inputs;
		this.limits = limits;
	}

	/**
	 * Tells which data of the run the node reads, for the list of the readers. The code has no reference.
	 *
	 * @return each reference in the inputs of the node, also in their expressions
	 */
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

	/** Without the code and the inputs, because they can hold data of an OpenCelium user. */
	@Override
	public String toString() {
		return "PreparedScriptNode[alias=" + alias + ", path=" + path + "]";
	}

}
