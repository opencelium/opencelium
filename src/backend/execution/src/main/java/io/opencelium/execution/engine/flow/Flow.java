package io.opencelium.execution.engine.flow;

import java.util.List;

import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.OrderEntry;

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
	 * Executes the entries in sequence, each one after the end of the entry before it. After a node with an error, no later
	 * node starts, and the run is failed with the errors of this node.
	 * <p>
	 * An exception or an error of a node is an internal error. The run is then failed with the code {@code internal-error} at
	 * this node. The application log gets the error ID, the run ID, and the class and the lines of the exception. The text of
	 * the exception can hold a value of the run, so neither the log nor the error has it.
	 *
	 * @param order the order of the workflow
	 * @return the end of the run, after the end of each node that started
	 */
	public FlowEnd walk(List<OrderEntry> order) {
		throw new UnsupportedOperationException("The flow executes no node yet.");
	}

}
