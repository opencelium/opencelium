package io.opencelium.execution.testsupport.fake;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.engine.flow.ConditionCalculation;
import io.opencelium.execution.engine.flow.ConditionOutcome;
import io.opencelium.execution.testsupport.fixture.StopPoint;

/**
 * Gives the conditions of a flow without an expression. A test gives each condition its truth value or another outcome. A
 * condition without one, or a second calculation of 1 condition in the same rounds, is an error.
 */
public final class FakeConditions implements ConditionCalculation {

	private final Map<String, Supplier<ConditionOutcome>> outcomes = new HashMap<>();

	private final List<String> calculated = new CopyOnWriteArrayList<>();

	/** The condition of the IF has the truth value. */
	public FakeConditions with(String alias, boolean value) {
		return with(alias, () -> new ConditionOutcome.Calculated(value));
	}

	public FakeConditions with(String alias, List<Integer> rounds, boolean value) {
		return with(keyOf(alias, rounds), value);
	}

	/** @param outcome gives the outcome of the condition, or fails as a defect of the engine does */
	public FakeConditions with(String alias, Supplier<ConditionOutcome> outcome) {
		outcomes.put(alias, outcome);
		return this;
	}

	/**
	 * @param outcome gives the outcome of the condition, or fails as a defect of the engine does
	 * @return the point that holds the calculation open; after it, the condition has the outcome
	 */
	public StopPoint hold(String alias, Supplier<ConditionOutcome> outcome) {
		StopPoint open = new StopPoint();
		with(alias, () -> {
			open.run();
			return outcome.get();
		});
		return open;
	}

	/** Each condition stands for an expression, so no IF needs a place of an open node. */
	@Override
	public boolean runsAScript(String alias) {
		return false;
	}

	public ConditionOutcome calculate(OrderEntry.If entry) {
		return calculate(entry, List.of());
	}

	@Override
	public ConditionOutcome calculate(OrderEntry.If entry, List<Integer> rounds) {
		String key = keyOf(entry.alias(), rounds);
		if (calculated.contains(key)) {
			throw new AssertionError("The flow calculated the condition of " + key + " 2 times.");
		}
		calculated.add(key);
		Supplier<ConditionOutcome> ofEachRound = outcomes.getOrDefault(entry.alias(), () -> {
			throw new AssertionError("The test gives the condition of " + key + " no outcome.");
		});
		return outcomes.getOrDefault(key, ofEachRound).get();
	}

	private static String keyOf(String alias, List<Integer> rounds) {
		return rounds.isEmpty() ? alias : alias + rounds;
	}

	/** In the order of the starts. In a LOOP, the current rounds come after the alias: {@code if_1[2]}. */
	public List<String> calculated() {
		return List.copyOf(calculated);
	}

}
