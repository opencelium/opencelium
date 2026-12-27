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

/** Gives the truth value of each condition of 1 run that is a script. */
public final class ConditionScriptAction {

	private static final String TRUE = "true";

	private static final String FALSE = "false";

	private final Calculation calculation;

	private final ScriptRunner scripts;

	/**
	 * @param calculation calculates the expressions in the inputs
	 * @param scripts     runs the scripts of the run
	 */
	public ConditionScriptAction(Calculation calculation, ScriptRunner scripts) {
		this.calculation = calculation;
		this.scripts = scripts;
	}

	/**
	 * Reads the texts of the script 1 time for all executions of its IF.
	 *
	 * @param node the data of an IF whose condition is a script without a mistake
	 * @throws IllegalArgumentException when the condition is no script that the engine can run. A save refuses such a
	 *                                  script, and the message shows no value of it.
	 */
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

	/**
	 * Fills the inputs of the script and runs it 1 time. The script does not start when an input is incorrect. A condition
	 * changes no JSON type, so only the result {@code true} or {@code false} is a truth value. Each other result has the
	 * same error, also one that is too large for a field of a request, because a condition refuses it in each size.
	 *
	 * @param condition the script after its preparation
	 * @param round     the current rounds of the LOOPs around the IF, from the outer LOOP to the inner LOOP; empty for an
	 *                  IF outside a LOOP
	 * @param values    the values that the IF reads
	 * @return the truth value, or the errors of all incorrect inputs together, or the error of the script
	 * @throws java.util.concurrent.CancellationException when an interrupt of the thread ends the fill, and as
	 *                                                    {@link ScriptRunner#run} describes it
	 */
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
