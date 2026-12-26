package io.opencelium.execution.engine.intake;

import java.util.Map;

import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.ScriptNodeResult;

/**
 * Executes the script nodes of 1 run for its flow. When a script gave its value, the execution data of the run gets the
 * parts of it that later nodes read. A node with an error ends the run, so the execution data gets nothing then.
 */
final class ScriptNodes implements NodeExecution {

	private final Map<String, ReadyScript> nodes;

	private final ExecutionData data;

	/**
	 * @param nodes each script node of the workflow after its preparation, by its alias
	 * @param data  the values of the run, which the caller closes at the end of the run
	 */
	ScriptNodes(Map<String, ReadyScript> nodes, ExecutionData data) {
		this.nodes = nodes;
		this.data = data;
	}

	@Override
	public NodeOutcome execute(String alias) {
		ReadyScript node = nodes.get(alias);
		return switch (node.action()
			.execute(node.prepared(), RequestNodes.NO_ROUND, data.viewOf(alias, RequestNodes.NO_ROUND))) {
			case ScriptNodeResult.Done(String result) -> {
				data.scriptEnded(alias, RequestNodes.NO_ROUND, result);
				yield new NodeOutcome.Done(null);
			}
			case IncorrectNode incorrect -> RequestNodes.outcomeOf(incorrect);
		};
	}

}
