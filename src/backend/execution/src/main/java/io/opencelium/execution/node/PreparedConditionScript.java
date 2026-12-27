package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.reference.WorkflowReference;

/** The script that is the condition of 1 IF after its preparation, for each execution of the IF in a run. */
public final class PreparedConditionScript {

	private final String alias;

	private final String path;

	private final OpenValue.OfScript script;

	private final CalculationLimits limits;

	/**
	 * Only {@link ConditionScriptAction#prepare} makes a prepared script of a condition.
	 *
	 * @param alias  the alias of the IF
	 * @param path   the JSON Pointer of the IF in the workflow
	 * @param script the script with its place in the IF
	 * @param limits the limits of the run for each expression in an input, and for the text of each value
	 */
	PreparedConditionScript(String alias, String path, OpenValue.OfScript script, CalculationLimits limits) {
		this.alias = alias;
		this.path = path;
		this.script = script;
		this.limits = limits;
	}

	/**
	 * Tells which data of the run the IF reads, for the list of the readers. The code has no reference.
	 *
	 * @return each reference in the inputs of the script, also in their expressions
	 */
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

	/** Without the script, because its code and its inputs can hold data of an OpenCelium user. */
	@Override
	public String toString() {
		return "PreparedConditionScript[alias=" + alias + ", path=" + path + "]";
	}

}
