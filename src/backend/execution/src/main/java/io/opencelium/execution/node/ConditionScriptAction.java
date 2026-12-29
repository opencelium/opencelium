package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptForm;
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
		Supplier<IllegalArgumentException> refusal = () -> new IllegalArgumentException(
				"The engine cannot run the condition of the node " + node.alias() + " as a script.");
		OpenValueReader reader = new OpenValueReader(node.secretVariables(), false);
		if (!(reader.read(node.node().get(PlacedText.CONDITION), NodeField.CONDITION,
				refusal) instanceof OpenValue.OfScript script)) {
			throw refusal.get();
		}
		return new PreparedConditionScript(node.alias(), node.path(), script, node.calculationLimits());
	}

	public ConditionScriptResult execute(PreparedConditionScript condition, List<Integer> round, RunValues values) {
		NodeErrors errors = new NodeErrors(condition.alias(), condition.path(), round);
		RunFill run = new RunFill(condition.alias(), values, calculation, condition.limits(), Set.of());
		OpenValue.OfScript script = condition.script();
		Map<String, Object> inputs = ScriptInputs.filled(script.inputs(), run, errors);
		if (errors.isEmpty()) {
			NodeField place = script.place().inside(ScriptForm.KEY).asField();
			switch (scripts.run(script.code(), inputs)) {
				case ScriptOutcome.Returned(String json) when json.equals(TRUE) -> {
					return new ConditionScriptResult.TruthValue(true);
				}
				case ScriptOutcome.Returned(String json) when json.equals(FALSE) -> {
					return new ConditionScriptResult.TruthValue(false);
				}
				case ScriptOutcome.Returned _, ScriptOutcome.WrongResult _ -> errors.scriptWithoutATruthValue(place);
				case ScriptOutcome.NoValue reason -> errors.scriptWithoutAValue(place, reason);
			}
		}
		return new IncorrectNode(errors.list());
	}

}
