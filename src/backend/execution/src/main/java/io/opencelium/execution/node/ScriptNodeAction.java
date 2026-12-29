package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptRunner;

public final class ScriptNodeAction {

	private final Calculation calculation;

	private final ScriptRunner scripts;

	public ScriptNodeAction(Calculation calculation, ScriptRunner scripts) {
		this.calculation = calculation;
		this.scripts = scripts;
	}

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
