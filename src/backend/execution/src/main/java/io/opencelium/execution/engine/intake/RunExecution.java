package io.opencelium.execution.engine.intake;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.path.EvaluationThreads;

/** Executes the workflow of 1 run after its examination, from the start of its flow to its end. */
@Component
public final class RunExecution {

	private final NodeAction nodes;

	private final EvaluationThreads evaluations;

	/**
	 * @param nodes       prepares, fills and sends each node that sends a request
	 * @param evaluations evaluate the path of each reference to the result of an earlier node
	 */
	public RunExecution(NodeAction nodes, EvaluationThreads evaluations) {
		this.nodes = nodes;
		this.evaluations = evaluations;
	}

	/**
	 * Executes the run on the current thread and returns after its end. It reports the start of the run, the start and the
	 * end of each node, and the end of the run. The execution data of the run ends before the return, also after an error.
	 *
	 * @param message the data of a run whose workflow has no mistake and only {@code request} nodes
	 * @param reports gets each change of the run
	 */
	void execute(JobMessage message, RunReports reports) {
		throw new UnsupportedOperationException("The engine executes no run yet.");
	}

}
