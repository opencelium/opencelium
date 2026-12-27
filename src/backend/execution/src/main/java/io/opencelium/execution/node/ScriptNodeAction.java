package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptOutcome;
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
	 * @throws IllegalArgumentException when the engine cannot run the node. A save refuses such a node, and the message
	 *                                  shows no value of it.
	 */
	public PreparedScriptNode prepare(NodeInput node) {
		Supplier<IllegalArgumentException> refusal = () -> new IllegalArgumentException(
				"The engine cannot run the script of the node " + node.alias() + ".");
		if (!(node.node().get(PlacedScript.CODE) instanceof String code)) {
			throw refusal.get();
		}
		Map<String, Object> inputs = OpenValueReader.inputsOf(node.node().get(PlacedScript.INPUTS),
				JsonPlace.ofFull(NodeField.INPUTS), node.secretVariables(), refusal);
		return new PreparedScriptNode(node.alias(), node.path(), code, inputs, node.calculationLimits());
	}

	/**
	 * Fills the inputs of the node and runs its script 1 time. The script does not start when an input is incorrect.
	 *
	 * @param node   the node after its preparation
	 * @param round  the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a node
	 *               outside a LOOP
	 * @param values the values that the node reads
	 * @return the value of the script, or the errors of all incorrect inputs together, or the error of the script
	 * @throws java.util.concurrent.CancellationException when an interrupt of the thread ends the fill, and as
	 *                                                    {@link ScriptRunner#run} describes it
	 */
	public ScriptNodeResult execute(PreparedScriptNode node, List<Integer> round, RunValues values) {
		NodeErrors errors = new NodeErrors(node.alias(), node.path(), round);
		RunFill run = new RunFill(node.alias(), values, calculation, node.limits(), Set.of());
		Map<String, Object> inputs = ScriptInputs.filled(node.inputs(), run, errors);
		if (errors.isEmpty()) {
			switch (scripts.run(node.code(), inputs)) {
				case ScriptOutcome.Returned(String json) -> {
					return new ScriptNodeResult.Done(json);
				}
				case ScriptOutcome.NoValue reason -> errors.scriptWithoutAValue(NodeField.SCRIPT, reason);
			}
		}
		return new IncorrectNode(errors.list());
	}

}
