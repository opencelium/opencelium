package io.opencelium.execution.testsupport.fake;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.testsupport.fixture.StopPoint;

/**
 * Executes the nodes of a flow without a request. Each node is done with the status code 200, until a test gives it another
 * outcome. A test can hold a node open and end it later, so that the nodes of 2 branches end in each order. The fake also
 * keeps the reports that the flow made before each node, so a test sees what occurred before it.
 */
public final class FakeNodes implements NodeExecution {

	private final RecordedReports reports;

	private final Map<String, Supplier<NodeOutcome>> outcomes = new HashMap<>();

	private final Map<String, List<String>> stepsBefore = new ConcurrentHashMap<>();

	/** @param reports the reports of the same flow */
	public FakeNodes(RecordedReports reports) {
		this.reports = reports;
	}

	/** @param outcome gives the outcome of the node, or fails as a defect of the engine does */
	public FakeNodes with(String alias, Supplier<NodeOutcome> outcome) {
		outcomes.put(alias, outcome);
		return this;
	}

	/** @return the point that holds the node open; after it, the node is done with the status code 200 */
	public StopPoint hold(String alias) {
		return hold(alias, () -> new NodeOutcome.Done(200));
	}

	/**
	 * @param outcome gives the outcome of the node, or fails as a defect of the engine does
	 * @return the point that holds the node open; after it, the node has the outcome
	 */
	public StopPoint hold(String alias, Supplier<NodeOutcome> outcome) {
		StopPoint open = new StopPoint();
		with(alias, () -> {
			open.run();
			return outcome.get();
		});
		return open;
	}

	@Override
	public NodeOutcome execute(String alias) {
		if (stepsBefore.put(alias, reports.steps()) != null) {
			throw new AssertionError("The flow executed the node " + alias + " 2 times.");
		}
		return outcomes.getOrDefault(alias, () -> new NodeOutcome.Done(200)).get();
	}

	/** @return the lines of {@link RecordedReports#steps()} at the start of the execution of the node, which executed */
	public List<String> stepsBefore(String alias) {
		List<String> steps = stepsBefore.get(alias);
		if (steps == null) {
			throw new AssertionError("The flow did not execute the node " + alias + ".");
		}
		return steps;
	}

}
