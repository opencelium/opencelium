package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.ConditionCalculation;
import io.opencelium.execution.engine.flow.ConditionOutcome;
import io.opencelium.execution.node.BlockErrors;
import io.opencelium.execution.node.ConditionScriptResult;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.Pauses;

final class RunConditions implements ConditionCalculation {

	private final Calculation calculation;

	private final CalculationLimits limits;

	private final Map<String, ReadyCondition> conditions;

	private final ExecutionData data;

	private final RunStop stop;

	RunConditions(Calculation calculation, CalculationLimits limits, Map<String, ReadyCondition> conditions,
			ExecutionData data, RunStop stop) {
		this.calculation = calculation;
		this.limits = limits;
		this.conditions = conditions;
		this.data = data;
		this.stop = stop;
	}

	@Override
	public boolean runsAScript(String alias) {
		return conditions.get(alias) instanceof ReadyCondition.OfScript;
	}

	@Override
	public ConditionOutcome calculate(OrderEntry.If entry, List<Integer> rounds) {
		return stop.resultBeforeTheStop(() -> outcomeOf(entry, rounds)).orElseGet(ConditionOutcome.Stopped::new);
	}

	private ConditionOutcome outcomeOf(OrderEntry.If entry, List<Integer> rounds) {
		String alias = entry.alias();
		RunValues values = data.viewOf(alias, rounds);
		return switch (conditions.get(alias)) {
			case ReadyCondition.OfExpression(PreparedExpression expression, String path) ->
				switch (calculation.condition(expression, values, limits)) {
					case CalculationResult.Calculated<Boolean>(Boolean value, _) -> withTheTruthValue(value, entry, rounds);
					case CalculationResult.Failed<Boolean> failed -> new ConditionOutcome.Failed(
							PartErrors.of(BlockErrors.conditionWithoutResult(alias, path, failed)));
				};
			case ReadyCondition.OfScript script ->
				switch (script.action().execute(script.prepared(), rounds, values)) {
					case ConditionScriptResult.OfAValue _ when stop.isSet() -> new ConditionOutcome.Stopped();
					case ConditionScriptResult.TruthValue(boolean value) -> withTheTruthValue(value, entry, rounds);
					case ConditionScriptResult.RefusedValue(IncorrectNode error) -> failedWith(error);
					case IncorrectNode incorrect -> failedWith(incorrect);
				};
		};
	}

	private static ConditionOutcome failedWith(IncorrectNode incorrect) {
		return new ConditionOutcome.Failed(incorrect.errors().stream().map(PartErrors::of).toList());
	}

	private ConditionOutcome withTheTruthValue(boolean value, OrderEntry.If entry, List<Integer> rounds) {
		endReadsOfTheDecision(value, entry, rounds);
		return new ConditionOutcome.Calculated(value);
	}

	/** The reads of the IF and of the branch that does not execute end. */
	void endReadsOfTheDecision(boolean value, OrderEntry.If entry, List<Integer> rounds) {
		data.readsEnded(entry.alias(), rounds);
		endReadsOf(value ? entry.otherwise() : entry.then(), rounds, new Pauses());
	}

	private void endReadsOf(List<OrderEntry> notExecuted, List<Integer> rounds, Pauses pauses) {
		for (OrderEntry entry : notExecuted) {
			data.readsEnded(entry.alias(), rounds);
			switch (entry) {
				case OrderEntry.If decision -> {
					endReadsOf(decision.then(), rounds, pauses);
					endReadsOf(decision.otherwise(), rounds, pauses);
				}
				case OrderEntry.Parallel parallel ->
					parallel.branches().forEach(branch -> endReadsOf(branch, rounds, pauses));
				case OrderEntry.Step _, OrderEntry.Script _, OrderEntry.Loop _ -> {
					// The execution data ends the reads of the nodes in a LOOP together with the ones of the LOOP.
				}
			}
			pauses.letOtherRunsWork();
		}
	}

}
