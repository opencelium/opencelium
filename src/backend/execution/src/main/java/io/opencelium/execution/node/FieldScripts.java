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

final class FieldScripts {

	private final ScriptRunner scripts;

	private final Calculation calculation;

	private final CalculationLimits limits;

	/** After it, no other script of the execution starts, because each of them could need the full time too. */
	private Outcome.IncorrectScript aboveALimit;

	private final List<NodeError> errorsOfTheScripts = new ArrayList<>();

	FieldScripts(ScriptRunner scripts, Calculation calculation, CalculationLimits limits) {
		this.scripts = scripts;
		this.calculation = calculation;
		this.limits = limits;
	}

	Outcome outcomeOf(OpenValue.OfScript script, RunFill run, NodeErrors errors) {
		// After a script above a limit, this one does not start in any case, so the stop must not count as the reason.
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

	List<NodeError> errors() {
		return List.copyOf(errorsOfTheScripts);
	}

	private Outcome valueOf(String json, OpenValue.OfScript script, NodeErrors errors) {
		// The calculation reads the text, because it limits the memory: the value can need many times the one of its
		// text.
		return switch (calculation.valueOfJson(json, limits)) {
			case CalculationResult.Calculated<Object>(Object value, _) -> new Outcome.Given(RunValue.of(value));
			case CalculationResult.Failed<Object> failure when failure.error() == CalculationError.ABOVE_LIMIT -> {
				errors.scriptWithATooLargeValue(fieldOf(script));
				aboveALimit = new Outcome.IncorrectScript(errors.list());
				yield aboveALimit;
			}
			// The script runner examined the text, but the JVM cannot hold each exponent of a number.
			case CalculationResult.Failed<Object> _ -> withoutAValue(script, new ScriptOutcome.WrongResult(), errors);
		};
	}

	private static Outcome.IncorrectScript withoutAValue(OpenValue.OfScript script, ScriptOutcome.NoValue reason,
			NodeErrors errors) {
		errors.scriptWithoutAValue(fieldOf(script), reason);
		return new Outcome.IncorrectScript(errors.list());
	}

	private static NodeField fieldOf(OpenValue.OfScript script) {
		return script.place().inside(ScriptForm.KEY).asField();
	}

}
