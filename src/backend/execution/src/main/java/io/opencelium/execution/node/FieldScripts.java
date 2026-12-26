package io.opencelium.execution.node;

import java.util.Map;

import io.opencelium.execution.node.RunFill.Outcome;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationError;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.script.ScriptForm;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptRunner;

/**
 * Runs the scripts that give a value of 1 node in 1 execution. After a script or a result above a limit, no other script
 * of the execution starts, because each of them could need the full time too.
 */
final class FieldScripts {

	private final ScriptRunner scripts;

	private final Calculation calculation;

	private final CalculationLimits limits;

	/** {@code null} until a script or its result is above a limit. */
	private Outcome.IncorrectScript aboveALimit;

	/**
	 * @param scripts     runs the scripts of the run
	 * @param calculation reads the result of a script, because the value can need many times the memory of its text
	 * @param limits      the limits of the run for each value that a node gets
	 */
	FieldScripts(ScriptRunner scripts, Calculation calculation, CalculationLimits limits) {
		this.scripts = scripts;
		this.calculation = calculation;
		this.limits = limits;
	}

	/**
	 * Fills the inputs of a script and runs it 1 time. It does not start when an input is incorrect.
	 *
	 * @param script the script of a field
	 * @param run    gives the values of its inputs
	 * @param errors has no error yet, and gets the ones of this script
	 */
	Outcome outcomeOf(OpenValue.OfScript script, RunFill run, NodeErrors errors) {
		Map<String, Object> inputs = ScriptInputs.filled(script.inputs(), run, errors);
		if (!errors.isEmpty()) {
			return new Outcome.IncorrectScript(errors.list());
		}
		if (aboveALimit != null) {
			return aboveALimit;
		}
		return switch (scripts.run(script.code(), inputs)) {
			case ScriptOutcome.Returned(String json) -> valueOf(json, script, errors);
			case ScriptOutcome.AboveLimit limit -> {
				aboveALimit = withoutAValue(script, limit, errors);
				yield aboveALimit;
			}
			case ScriptOutcome.NoValue reason -> withoutAValue(script, reason, errors);
		};
	}

	private Outcome valueOf(String json, OpenValue.OfScript script, NodeErrors errors) {
		return switch (calculation.valueOfJson(json, limits)) {
			case CalculationResult.Calculated<Object>(Object value, _) -> new Outcome.Given(RunValue.of(value));
			case CalculationResult.Failed<Object> failure when failure.error() == CalculationError.ABOVE_LIMIT -> {
				errors.scriptWithATooLargeValue(fieldOf(script));
				aboveALimit = new Outcome.IncorrectScript(errors.list());
				yield aboveALimit;
			}
			// The script runner examined the text, but the JVM cannot keep each exponent of a number.
			case CalculationResult.Failed<Object> _ -> withoutAValue(script, new ScriptOutcome.WrongResult(), errors);
		};
	}

	private static Outcome.IncorrectScript withoutAValue(OpenValue.OfScript script, ScriptOutcome.NoValue reason,
			NodeErrors errors) {
		errors.scriptWithoutAValue(fieldOf(script), reason);
		return new Outcome.IncorrectScript(errors.list());
	}

	/** Only for an error: the names around the script can be long. */
	private static NodeField fieldOf(OpenValue.OfScript script) {
		return script.place().inside(ScriptForm.KEY).asField();
	}

}
