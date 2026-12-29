package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.LoopExecution;
import io.opencelium.execution.engine.flow.LoopStart;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;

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
	public LoopStart start(String loop, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void roundEnded(String loop, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void ended(String loop, List<Integer> rounds) {
		throw new UnsupportedOperationException();
	}

}
