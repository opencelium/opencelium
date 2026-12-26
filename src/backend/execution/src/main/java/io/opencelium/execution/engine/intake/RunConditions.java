package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.ConditionCalculation;
import io.opencelium.execution.engine.flow.ConditionOutcome;
import io.opencelium.execution.engine.shared.Pauses;
import io.opencelium.execution.node.ConditionErrors;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;

/**
 * Calculates the conditions of 1 run for its flow, with the values of the run. After a condition, it also tells the
 * execution data which nodes do not execute, so that the run deletes the values that only they read. An IF without a truth
 * value ends the run, so the values then stay until this end.
 */
final class RunConditions implements ConditionCalculation {

	private final Calculation calculation;

	private final CalculationLimits limits;

	private final Map<String, ReadyCondition> conditions;

	private final ExecutionData data;

	/**
	 * @param limits     the limits of the run for each calculation
	 * @param conditions the condition of each IF of the workflow after its preparation, by the alias of the IF
	 * @param data       the values of the run, which the caller closes at the end of the run
	 */
	RunConditions(Calculation calculation, CalculationLimits limits, Map<String, ReadyCondition> conditions,
			ExecutionData data) {
		this.calculation = calculation;
		this.limits = limits;
		this.conditions = conditions;
		this.data = data;
	}

	@Override
	public ConditionOutcome calculate(OrderEntry.If entry) {
		String alias = entry.alias();
		ReadyCondition condition = conditions.get(alias);
		return switch (calculation.condition(condition.expression(), data.viewOf(alias, RequestNodes.NO_ROUND), limits)) {
			case CalculationResult.Calculated<Boolean>(Boolean value, _) -> {
				data.readsEnded(alias, RequestNodes.NO_ROUND);
				endReadsOf(value ? entry.otherwise() : entry.then(), new Pauses());
				yield new ConditionOutcome.Calculated(value);
			}
			case CalculationResult.Failed<Boolean> failed ->
				new ConditionOutcome.Failed(
						PartErrors.of(ConditionErrors.withoutResult(alias, condition.path(), failed)));
		};
	}

	/**
	 * Ends the reads of each node in a branch that does not execute, also in its blocks. No other IF looks at these nodes
	 * again, so all IFs of a run together look at each node 1 time or less. The branch can have very many nodes, so the work
	 * has pauses.
	 */
	private void endReadsOf(List<OrderEntry> notExecuted, Pauses pauses) {
		for (OrderEntry entry : notExecuted) {
			data.readsEnded(entry.alias(), RequestNodes.NO_ROUND);
			switch (entry) {
				case OrderEntry.If decision -> {
					endReadsOf(decision.then(), pauses);
					endReadsOf(decision.otherwise(), pauses);
				}
				case OrderEntry.Parallel parallel -> parallel.branches().forEach(branch -> endReadsOf(branch, pauses));
				case OrderEntry.Step _, OrderEntry.Script _, OrderEntry.Loop _ -> {
					// The execution data ends the reads of the nodes in a LOOP together with the ones of the LOOP.
				}
			}
			pauses.letOtherRunsWork();
		}
	}

}
