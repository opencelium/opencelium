package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationError;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptRunner;

public final class LoopScriptAction {

	private final Calculation calculation;

	private final ScriptRunner scripts;

	public LoopScriptAction(Calculation calculation, ScriptRunner scripts) {
		this.calculation = calculation;
		this.scripts = scripts;
	}

	public PreparedLoopScript prepare(NodeInput node) {
		return new PreparedLoopScript(BlockScript.in(node, PlacedText.ITEMS, NodeField.ITEMS));
	}

	public LoopScriptResult execute(PreparedLoopScript loop, List<Integer> round, RunValues values) {
		BlockScript items = loop.items();
		NodeErrors errors = new NodeErrors(items.alias(), items.path(), round);
		RunFill run = new RunFill(items.alias(), values, calculation, items.limits(), Set.of());
		Map<String, Object> inputs = ScriptInputs.filled(items.script().inputs(), run, errors);
		if (errors.isEmpty()) {
			switch (scripts.run(items.script().code(), inputs)) {
				case ScriptOutcome.Returned(String json) -> {
					return resultOf(json, items, errors);
				}
				case ScriptOutcome.WrongResult _ -> errors.scriptWithoutAList(items.place());
				case ScriptOutcome.NoValue reason -> errors.scriptWithoutAValue(items.place(), reason);
			}
		}
		return new IncorrectNode(errors.list());
	}

	private LoopScriptResult resultOf(String json, BlockScript items, NodeErrors errors) {
		// The calculation reads the text, because it limits the memory: the list can need many times the one of its
		// text.
		switch (calculation.valueOfJson(json, items.limits())) {
			case CalculationResult.Calculated<Object>(Object value, _) when value == null -> {
				return new LoopScriptResult.Items(List.of());
			}
			case CalculationResult.Calculated<Object>(List<?> list, _) -> {
				return new LoopScriptResult.Items(list);
			}
			case CalculationResult.Calculated<Object> _ -> errors.scriptWithoutAList(items.place());
			case CalculationResult.Failed<Object> failure when failure.error() == CalculationError.ABOVE_LIMIT ->
				errors.scriptWithATooLargeValue(items.place());
			// The script runner examined the text, but the JVM cannot hold each exponent of a number.
			case CalculationResult.Failed<Object> _ ->
				errors.scriptWithoutAValue(items.place(), new ScriptOutcome.WrongResult());
		}
		return new IncorrectNode(errors.list());
	}

}
