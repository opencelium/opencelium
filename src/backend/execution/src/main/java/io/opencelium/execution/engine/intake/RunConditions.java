package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.ConditionCalculation;
import io.opencelium.execution.engine.flow.ConditionOutcome;
import io.opencelium.execution.node.ConditionErrors;
import io.opencelium.execution.node.ConditionScriptResult;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.Pauses;

/**
 * Calculates the conditions of 1 run for its flow, with the values of the run: an expression with the calculation, and a
 * script with the script runner of the run. After a condition, it also tells the execution data which nodes do not execute,
 * so that the run deletes the values that only they read. An IF without a truth value ends the run, so the values then stay
 * until this end. The stop of the run ends an open calculation, and no condition starts after it. An open script comes to its
 * end: its error is an error of the IF, but its truth value selects no branch.
 */
final class RunConditions implements ConditionCalculation {

	private final Calculation calculation;

	private final CalculationLimits limits;

	private final Map<String, ReadyCondition> conditions;

	private final ExecutionData data;

	private final RunStop stop;

	/**
	 * @param limits     the limits of the run for each calculation of an expression
	 * @param conditions the condition of each IF of the workflow after its preparation, by the alias of the IF
	 * @param data       the values of the run, which the caller closes at the end of the run
	 * @param stop       the stop of the run
	 */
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
	public ConditionOutcome calculate(OrderEntry.If entry) {
		return stop.resultBeforeTheStop(() -> outcomeOf(entry)).orElseGet(ConditionOutcome.Stopped::new);
	}

	private ConditionOutcome outcomeOf(OrderEntry.If entry) {
		String alias = entry.alias();
		RunValues values = data.viewOf(alias, RequestNodes.NO_ROUND);
		return switch (conditions.get(alias)) {
			case ReadyCondition.OfExpression(PreparedExpression expression, String path) ->
				switch (calculation.condition(expression, values, limits)) {
					case CalculationResult.Calculated<Boolean>(Boolean value, _) -> withTheTruthValue(value, entry);
					case CalculationResult.Failed<Boolean> failed -> new ConditionOutcome.Failed(
							PartErrors.of(ConditionErrors.withoutResult(alias, path, failed)));
				};
			case ReadyCondition.OfScript script ->
				switch (script.action().execute(script.prepared(), RequestNodes.NO_ROUND, values)) {
					case ConditionScriptResult.TruthValue _ when stop.isSet() -> new ConditionOutcome.Stopped();
					case ConditionScriptResult.TruthValue(boolean value) -> withTheTruthValue(value, entry);
					case IncorrectNode incorrect -> new ConditionOutcome.Failed(
							incorrect.errors().stream().map(PartErrors::of).toList());
				};
		};
	}

	/** Ends the reads of the IF and of the branch that does not execute. */
	private ConditionOutcome withTheTruthValue(boolean value, OrderEntry.If entry) {
		data.readsEnded(entry.alias(), RequestNodes.NO_ROUND);
		endReadsOf(value ? entry.otherwise() : entry.then(), new Pauses());
		return new ConditionOutcome.Calculated(value);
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
