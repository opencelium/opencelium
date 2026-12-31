package io.opencelium.execution.testsupport.fake;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.RunWait;
import io.opencelium.execution.testsupport.fixture.StopPoint;

/**
 * Executes the nodes of a flow without a request. Each node is done with the status code 200, until a test gives it another
 * outcome. A test can hold a node open and end it later, so that the nodes of 2 branches end in each order. The fake also
 * keeps the reports that the flow made before each node, so a test sees what occurred before it.
 */
public final class FakeNodes implements NodeExecution {

	private final RecordedReports reports;

	private final Map<String, Function<RunWait, NodeOutcome>> outcomes = new HashMap<>();

	private final Map<String, BiFunction<RunWait, RequestTurn, NodeOutcome>> outcomesWithTurns = new HashMap<>();

	private final Map<String, List<String>> stepsBefore = new ConcurrentHashMap<>();

	/** @param reports the reports of the same flow */
	public FakeNodes(RecordedReports reports) {
		this.reports = reports;
	}

	/** @param outcome gives the outcome of the node, or fails as a defect of the engine does */
	public FakeNodes with(String alias, Supplier<NodeOutcome> outcome) {
		return withAWait(alias, _ -> outcome.get());
	}

	public FakeNodes withAWait(String alias, Function<RunWait, NodeOutcome> outcome) {
		outcomes.put(alias, outcome);
		return this;
	}

	public FakeNodes withAWait(String alias, List<Integer> rounds, Function<RunWait, NodeOutcome> outcome) {
		return withAWait(keyOf(alias, rounds), outcome);
	}

	/** Only for a flow with turns. The outcome must ask for a turn before each request, as the action of a node does. */
	public FakeNodes withTurns(String alias, BiFunction<RunWait, RequestTurn, NodeOutcome> outcome) {
		outcomesWithTurns.put(alias, outcome);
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

	public FakeNodes with(String alias, List<Integer> rounds, Supplier<NodeOutcome> outcome) {
		return with(keyOf(alias, rounds), outcome);
	}

	public StopPoint hold(String alias, List<Integer> rounds) {
		return hold(keyOf(alias, rounds));
	}

	public StopPoint hold(String alias, List<Integer> rounds, Supplier<NodeOutcome> outcome) {
		return hold(keyOf(alias, rounds), outcome);
	}

	@Override
	public NodeOutcome execute(String alias, List<Integer> rounds, RunWait wait, RequestTurn turn) {
		if (!outcomesWithTurns.containsKey(alias)) {
			return executeWithoutTurns(alias, rounds, wait);
		}
		keepTheStepsBefore(keyOf(alias, rounds));
		return outcomesWithTurns.get(alias).apply(wait, turn);
	}

	private NodeOutcome executeWithoutTurns(String alias, List<Integer> rounds, RunWait wait) {
		String key = keyOf(alias, rounds);
		keepTheStepsBefore(key);
		Function<RunWait, NodeOutcome> ofEachRound = outcomes.getOrDefault(alias, _ -> new NodeOutcome.Done(200));
		return outcomes.getOrDefault(key, ofEachRound).apply(wait);
	}

	private void keepTheStepsBefore(String node) {
		if (stepsBefore.put(node, reports.steps()) != null) {
			throw new AssertionError("The flow executed the node " + node + " 2 times.");
		}
	}

	private static String keyOf(String alias, List<Integer> rounds) {
		return rounds.isEmpty() ? alias : alias + rounds;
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
