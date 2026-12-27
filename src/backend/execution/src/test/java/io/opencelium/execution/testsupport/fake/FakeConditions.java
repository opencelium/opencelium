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
 * condition without one, or a second calculation of 1 condition, is an error.
 */
public final class FakeConditions implements ConditionCalculation {

	private final Map<String, Supplier<ConditionOutcome>> outcomes = new HashMap<>();

	private final List<String> calculated = new CopyOnWriteArrayList<>();

	/** The condition of the IF has the truth value. */
	public FakeConditions with(String alias, boolean value) {
		return with(alias, () -> new ConditionOutcome.Calculated(value));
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

	@Override
	public ConditionOutcome calculate(OrderEntry.If entry) {
		if (calculated.contains(entry.alias())) {
			throw new AssertionError("The flow calculated the condition of " + entry.alias() + " 2 times.");
		}
		calculated.add(entry.alias());
		return outcomes.getOrDefault(entry.alias(), () -> {
			throw new AssertionError("The test gives the condition of " + entry.alias() + " no outcome.");
		}).get();
	}

	/** @return the alias of each IF whose condition the flow calculated, in the order of the starts */
	public List<String> calculated() {
		return List.copyOf(calculated);
	}

}
