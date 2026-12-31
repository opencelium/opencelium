package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;

import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.RunWait;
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
	public NodeOutcome execute(String alias, List<Integer> rounds, RunWait wait, RequestTurn turn) {
		ReadyScript node = nodes.get(alias);
		return stop
			.resultBeforeTheStop(() -> node.action().execute(node.prepared(), rounds, data.viewOf(alias, rounds)))
			.map(result -> outcomeOf(result, alias, rounds))
			.orElseGet(() -> new NodeOutcome.Stopped(null));
	}

	private NodeOutcome outcomeOf(ScriptNodeResult result, String alias, List<Integer> rounds) {
		return switch (result) {
			case ScriptNodeResult.Done(String value) -> {
				data.scriptEnded(alias, rounds, value);
				yield new NodeOutcome.Done(null);
			}
			case IncorrectNode incorrect -> RequestNodes.outcomeOf(incorrect);
		};
	}

}
