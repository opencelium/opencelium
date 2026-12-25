package io.opencelium.execution.engine;

import java.util.List;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.execution.node.NodeAction;

/**
 * Examines the full workflow of a run before its first request, so that a run with a mistake does not fail in the middle
 * and leave incomplete data in the external systems. It sends nothing.
 */
@Component
public final class RunPreparation {

	private final NodeAction nodes;

	/** @param nodes prepares each node that sends a request */
	public RunPreparation(NodeAction nodes) {
		this.nodes = nodes;
	}

	/**
	 * Finds each mistake that needs no value of the run, also at a node that the run possibly does not reach:
	 * <ul>
	 * <li>A field with a fixed value is incorrect. The error has the code of {@link NodeAction#prepare}, in lower case with
	 * hyphens.</li>
	 * <li>The engine cannot read an expression or a reference, or the node with a reference cannot read its data. The error
	 * has the code, the path and the position that the same mistake gets at the save of a workflow. So only an error of the
	 * expression itself has a position, and an error of a reference in an expression has none.</li>
	 * <li>A LOOP node gives {@code loop-not-supported} with the path of the node.</li>
	 * </ul>
	 * An {@code operation} node gives the errors of its expressions and its references. It gives none for its fixed fields,
	 * because a job message does not hold the data of its connector yet. It does not hide a mistake of another node.
	 *
	 * @param message the data of the run, with a workflow that core examined at its save
	 * @return the errors of all nodes together, 100 or less; empty for a correct workflow. No message shows a value of the
	 *         workflow.
	 */
	public List<ReportedError> errorsOf(JobMessage message) {
		throw new UnsupportedOperationException();
	}

}
