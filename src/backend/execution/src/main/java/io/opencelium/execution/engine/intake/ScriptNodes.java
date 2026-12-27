package io.opencelium.execution.engine.intake;

import java.util.Map;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.ScriptNodeResult;

/**
 * Executes the script nodes of 1 run for its flow. When a script gave its value, the execution data of the run gets the
 * parts of it that later nodes read. A node with an error ends the run, so the execution data gets nothing then.
 * <p>
 * The stop of the run ends the calculation of the inputs, and a node whose script did not start is stopped. A node whose
 * script is open at the stop gets its usual result.
 */
final class ScriptNodes implements NodeExecution {

	private final Map<String, ReadyScript> nodes;

	private final ExecutionData data;

	private final RunStop stop;

	/**
	 * @param nodes each script node of the workflow after its preparation, by its alias
	 * @param data  the values of the run, which the caller closes at the end of the run
	 * @param stop  the stop of the run, which the script runner of the nodes has too
	 */
	ScriptNodes(Map<String, ReadyScript> nodes, ExecutionData data, RunStop stop) {
		this.nodes = nodes;
		this.data = data;
		this.stop = stop;
	}

	@Override
	public NodeOutcome execute(String alias) {
		ReadyScript node = nodes.get(alias);
		return stop
			.resultBeforeTheStop(() -> node.action()
				.execute(node.prepared(), RequestNodes.NO_ROUND, data.viewOf(alias, RequestNodes.NO_ROUND)))
			.map(result -> outcomeOf(result, alias))
			.orElseGet(() -> new NodeOutcome.Stopped(null));
	}

	private NodeOutcome outcomeOf(ScriptNodeResult result, String alias) {
		return switch (result) {
			case ScriptNodeResult.Done(String value) -> {
				data.scriptEnded(alias, RequestNodes.NO_ROUND, value);
				yield new NodeOutcome.Done(null);
			}
			case IncorrectNode incorrect -> RequestNodes.outcomeOf(incorrect);
		};
	}

}
