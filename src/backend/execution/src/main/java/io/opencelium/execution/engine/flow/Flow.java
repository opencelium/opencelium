package io.opencelium.execution.engine.flow;

import java.util.List;
import java.util.concurrent.ThreadFactory;

import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.engine.shared.InternalErrors;

/**
 * The flow of 1 run: it walks through the order of the workflow and executes 1 entry after the other. It decides the state
 * of each node and the end state of the run.
 */
public final class Flow {

	private final String run;

	private final NodeExecution nodes;

	private final RunReports reports;

	/**
	 * @param run     the run ID, for the reports and for the application log
	 * @param nodes   executes each node of the run
	 * @param reports gets the start and the end of each node
	 */
	public Flow(String run, NodeExecution nodes, RunReports reports) {
		this.run = run;
		this.nodes = nodes;
		this.reports = reports;
	}

	/**
	 * @param run        the run ID, for the reports and for the application log
	 * @param nodes      executes each node of the run that sends a request
	 * @param conditions calculates the condition of each IF of the run
	 * @param reports    gets the start and the end of each node
	 * @param threads    makes 1 thread for each branch of a Parallel
	 */
	public Flow(String run, NodeExecution nodes, ConditionCalculation conditions, RunReports reports,
			ThreadFactory threads) {
		this(run, nodes, reports);
	}

	/**
	 * Executes the entries in sequence, each one after the end of the entry before it. After a node with an error, no later
	 * node starts, and the run is failed with the errors of this node.
	 * <p>
	 * An exception or an error of a node is an internal error. The run is then failed with the code {@code internal-error}
	 * at this node. The application log gets the error ID, the run ID, and the class and the lines of the exception. The
	 * text of the exception can hold a value of the run, so neither the log nor the error has it.
	 *
	 * @param order the order of the workflow
	 * @return the end of the run, after the end of each node that started
	 * @throws IllegalStateException when the order has an entry that is no step. The caller starts no such run.
	 */
	public FlowEnd walk(List<OrderEntry> order) {
		for (OrderEntry entry : order) {
			List<ReportedError> errors = switch (entry) {
				case OrderEntry.Step(String alias) -> executeNode(alias);
				case OrderEntry.Script _, OrderEntry.If _, OrderEntry.Loop _, OrderEntry.Parallel _ ->
					throw new IllegalStateException("The flow executes only steps, and this entry is another one.");
			};
			if (!errors.isEmpty()) {
				return new FlowEnd(RunEndState.FAILED, errors);
			}
		}
		return new FlowEnd(RunEndState.COMPLETED, List.of());
	}

	/** @return the errors of the node; empty for a node that is done */
	private List<ReportedError> executeNode(String alias) {
		reports.nodeStarted(run, alias);
		return switch (outcomeOf(alias)) {
			case NodeOutcome.Done(Integer statusCode) -> {
				reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.DONE, statusCode));
				yield List.of();
			}
			case NodeOutcome.Failed(Integer statusCode, List<ReportedError> errors) -> {
				reports.nodeEnded(new NodeEndReport(run, alias, NodeEndState.FAILED, statusCode));
				yield errors;
			}
		};
	}

	private NodeOutcome outcomeOf(String alias) {
		try {
			return nodes.execute(alias);
		}
		catch (RuntimeException | Error defect) {
			return new NodeOutcome.Failed(null, List.of(InternalErrors.ofNode(run, alias, defect)));
		}
	}

}
