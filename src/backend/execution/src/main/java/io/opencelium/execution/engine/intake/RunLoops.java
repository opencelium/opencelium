package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.LoopExecution;
import io.opencelium.execution.engine.flow.LoopStart;
import io.opencelium.execution.node.BlockErrors;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;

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
		throw new UnsupportedOperationException();
	}

	@Override
	public LoopStart start(String loop, List<Integer> rounds) {
		return stop.resultBeforeTheStop(() -> startOf(loop, rounds)).orElseGet(LoopStart.Stopped::new);
	}

	private LoopStart startOf(String loop, List<Integer> rounds) {
		ReadyItems ofTheLoop = items.get(loop);
		return switch (calculation.items(ofTheLoop.expression(), data.viewOf(loop, rounds), limits)) {
			case CalculationResult.Calculated<List<?>>(List<?> list, _) -> {
				data.loopStarted(loop, rounds, list);
				yield new LoopStart.Rounds(list.size(), ofTheLoop.concurrency());
			}
			case CalculationResult.Failed<List<?>> failed -> new LoopStart.Failed(
					List.of(PartErrors.of(BlockErrors.itemsWithoutResult(loop, ofTheLoop.path(), failed))));
		};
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
