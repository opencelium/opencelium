package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptRunner;

public final class ConditionScriptAction {

	private static final String TRUE = "true";

	private static final String FALSE = "false";

	private final Calculation calculation;

	private final ScriptRunner scripts;

	public ConditionScriptAction(Calculation calculation, ScriptRunner scripts) {
		this.calculation = calculation;
		this.scripts = scripts;
	}

	public PreparedConditionScript prepare(NodeInput node) {
		return new PreparedConditionScript(BlockScript.in(node, PlacedText.CONDITION, NodeField.CONDITION));
	}

	public ConditionScriptResult execute(PreparedConditionScript prepared, List<Integer> round, RunValues values) {
		BlockScript condition = prepared.condition();
		NodeErrors errors = new NodeErrors(condition.alias(), condition.path(), round);
		RunFill run = new RunFill(condition.alias(), values, calculation, condition.limits(), Set.of());
		Map<String, Object> inputs = ScriptInputs.filled(condition.script().inputs(), run, errors);
		if (errors.isEmpty()) {
			switch (scripts.run(condition.script().code(), inputs)) {
				case ScriptOutcome.Returned(String json) when json.equals(TRUE) -> {
					return new ConditionScriptResult.TruthValue(true);
				}
				case ScriptOutcome.Returned(String json) when json.equals(FALSE) -> {
					return new ConditionScriptResult.TruthValue(false);
				}
				case ScriptOutcome.Returned _ -> {
					errors.scriptWithoutATruthValue(condition.place());
					return new ConditionScriptResult.RefusedValue(new IncorrectNode(errors.list()));
				}
				case ScriptOutcome.WrongResult _ -> errors.scriptWithoutATruthValue(condition.place());
				case ScriptOutcome.NoValue reason -> errors.scriptWithoutAValue(condition.place(), reason);
			}
		}
		return new IncorrectNode(errors.list());
	}

}
