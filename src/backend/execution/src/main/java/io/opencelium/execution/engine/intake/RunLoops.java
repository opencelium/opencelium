package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.LoopExecution;
import io.opencelium.execution.engine.flow.LoopStart;
import io.opencelium.execution.node.BlockErrors;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.LoopScriptResult;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.ocel.RunValues;

final class RunLoops implements LoopExecution {

	private final Calculation calculation;

	private final CalculationLimits limits;

	private final Map<String, ReadyItems> items;

	private final ExecutionData data;

	private final RunStop stop;

	RunLoops(Calculation calculation, CalculationLimits limits, Map<String, ReadyItems> items, ExecutionData data,
			RunStop stop) {
		this.calculation = calculation;
		this.limits = limits;
		this.items = items;
		this.data = data;
		this.stop = stop;
	}

	@Override
	public boolean runsAScript(String loop) {
		return items.get(loop) instanceof ReadyItems.OfScript;
	}

	@Override
	public LoopStart start(String loop, List<Integer> rounds) {
		return stop.resultBeforeTheStop(() -> startOf(loop, rounds)).orElseGet(LoopStart.Stopped::new);
	}

	private LoopStart startOf(String loop, List<Integer> rounds) {
		RunValues values = data.viewOf(loop, rounds);
		return switch (items.get(loop)) {
			case ReadyItems.OfExpression(PreparedExpression expression, String path, int concurrency) ->
				switch (calculation.items(expression, values, limits)) {
					case CalculationResult.Calculated<List<?>>(List<?> list, _) ->
						withTheList(list, concurrency, loop, rounds);
					case CalculationResult.Failed<List<?>> failed -> new LoopStart.Failed(
							List.of(PartErrors.of(BlockErrors.itemsWithoutResult(loop, path, failed))));
				};
			case ReadyItems.OfScript script ->
				switch (script.action().execute(script.prepared(), rounds, values)) {
					case LoopScriptResult.Items(List<?> list) -> withTheList(list, script.concurrency(), loop, rounds);
					case IncorrectNode incorrect -> new LoopStart.Failed(
							incorrect.errors().stream().map(PartErrors::of).toList());
				};
		};
	}

	private LoopStart withTheList(List<?> list, int concurrency, String loop, List<Integer> rounds) {
		data.loopStarted(loop, rounds, list);
		return new LoopStart.Rounds(list.size(), concurrency);
	}

	@Override
	public void roundEnded(String loop, List<Integer> rounds) {
		data.roundEnded(loop, rounds);
	}

	@Override
	public void ended(String loop, List<Integer> rounds) {
		data.loopEnded(loop, rounds);
	}

}
