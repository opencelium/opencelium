package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptRunner;

/** Executes the script nodes of 1 run: it fills the inputs of a node and runs its script with them. */
public final class ScriptNodeAction {

	private final Calculation calculation;

	private final ScriptRunner scripts;

	/**
	 * @param calculation calculates the expressions in the inputs
	 * @param scripts     runs the scripts of the run
	 */
	public ScriptNodeAction(Calculation calculation, ScriptRunner scripts) {
		this.calculation = calculation;
		this.scripts = scripts;
	}

	/**
	 * Reads the texts of a script node 1 time for all its executions.
	 *
	 * @param node the data of a script node whose inputs and code have no mistake
	 */
	public PreparedScriptNode prepare(NodeInput node) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Fills the inputs of the node and runs its script 1 time. The script does not start when an input is incorrect.
	 *
	 * @param node   the node after its preparation
	 * @param round  the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a node
	 *               outside a LOOP
	 * @param values the values that the node reads
	 * @return the value of the script, or the errors of all incorrect inputs together, or the error of the script
	 */
	public ScriptNodeResult execute(PreparedScriptNode node, List<Integer> round, RunValues values) {
		throw new UnsupportedOperationException();
	}

}
