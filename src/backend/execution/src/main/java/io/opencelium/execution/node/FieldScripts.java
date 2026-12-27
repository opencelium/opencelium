package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.List;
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

	/** The errors of the scripts that ran until now, in the order of their runs. */
	private final List<NodeError> errorsOfTheScripts = new ArrayList<>();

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
	 * @throws java.util.concurrent.CancellationException when the script does not start because of the stop of the run, and
	 *                                                    also as {@link ScriptRunner#run} describes it
	 */
	Outcome outcomeOf(OpenValue.OfScript script, RunFill run, NodeErrors errors) {
		// After a script above a limit, this one does not start in each case, so the stop does not prevent it.
		if (aboveALimit == null) {
			scripts.refuseAfterTheStop();
		}
		Map<String, Object> inputs = ScriptInputs.filled(script.inputs(), run, errors);
		if (!errors.isEmpty()) {
			return new Outcome.IncorrectScript(errors.list());
		}
		if (aboveALimit != null) {
			return aboveALimit;
		}
		Outcome outcome = switch (scripts.run(script.code(), inputs)) {
			case ScriptOutcome.Returned(String json) -> valueOf(json, script, errors);
			case ScriptOutcome.AboveLimit limit -> {
				aboveALimit = withoutAValue(script, limit, errors);
				yield aboveALimit;
			}
			case ScriptOutcome.NoValue reason -> withoutAValue(script, reason, errors);
		};
		errorsOfTheScripts.addAll(errors.list());
		return outcome;
	}

	/**
	 * @return the error of each script that ran and gave no value for its field, also of one whose field was not examined
	 *         yet; empty when each of them gave a value
	 */
	List<NodeError> errors() {
		return List.copyOf(errorsOfTheScripts);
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
