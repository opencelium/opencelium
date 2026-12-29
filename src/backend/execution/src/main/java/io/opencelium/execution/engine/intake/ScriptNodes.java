package io.opencelium.execution.engine.intake;

import java.util.Map;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.ScriptNodeResult;

final class ScriptNodes implements NodeExecution {

	private final Map<String, ReadyScript> nodes;

	private final ExecutionData data;

	private final RunStop stop;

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
