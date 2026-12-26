package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.NodeRequest;
import io.opencelium.execution.data.RequestPart;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.FilledNode;
import io.opencelium.execution.node.FilledRequest;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeResult;
import io.opencelium.execution.path.ReceivedResponse;

/**
 * Executes the {@code request} nodes and the {@code operation} nodes of 1 run for its flow: it fills a node with the values
 * of the run and sends it. When the node is done, the execution data of the run gets the values that later nodes read. A
 * node with an error ends the run, so no later node reads its values and the execution data does not get them.
 */
final class RequestNodes implements NodeExecution {

	/** The flow executes no LOOP, so each node is outside a LOOP. */
	static final List<Integer> NO_ROUND = List.of();

	private final NodeAction action;

	private final Map<String, ReadyNode> nodes;

	private final ExecutionData data;

	/**
	 * @param nodes each node of the workflow after its preparation, by its alias
	 * @param data  the values of the run, which the caller closes at the end of the run
	 */
	RequestNodes(NodeAction action, Map<String, ReadyNode> nodes, ExecutionData data) {
		this.action = action;
		this.nodes = nodes;
		this.data = data;
	}

	@Override
	public NodeOutcome execute(String alias) {
		ReadyNode node = nodes.get(alias);
		return switch (action.fill(node.prepared(), NO_ROUND, data.viewOf(alias, NO_ROUND))) {
			case FilledNode filled -> send(filled, node);
			case IncorrectNode incorrect -> outcomeOf(incorrect);
		};
	}

	private NodeOutcome send(FilledNode filled, ReadyNode node) {
		return switch (action.send(filled, node.keptValues(), node.secrets())) {
			case NodeResult.Done(ReceivedResponse response, FilledRequest request) -> {
				data.nodeEnded(filled.alias(), NO_ROUND, requestOf(request), response);
				yield new NodeOutcome.Done(response.statusCode());
			}
			case NodeResult.FailedRequest failed -> outcomeOf(failed);
			case NodeResult.Stopped _ ->
				throw new UnsupportedOperationException("The stop of a node is not implemented yet.");
			case IncorrectNode incorrect -> outcomeOf(incorrect);
		};
	}

	/** The node and its error can have 2 status codes, for example when an authentication step fails after a page of a list. */
	private static NodeOutcome outcomeOf(NodeResult.FailedRequest failed) {
		return new NodeOutcome.Failed(failed.lastStatusCode(),
				List.of(new ReportedError(failed.alias(), failed.path(), failed.code().text(), null, null, failed.step(),
						failed.statusCode(), null, failed.message())));
	}

	/** The engine sent no request, so the node has no status code. */
	private static NodeOutcome outcomeOf(IncorrectNode incorrect) {
		return new NodeOutcome.Failed(null, incorrect.errors().stream().map(PartErrors::of).toList());
	}

	private static NodeRequest requestOf(FilledRequest filled) {
		return new NodeRequest(partOf(filled, "path"), partOf(filled, "query"), partOf(filled, "header"),
				partOf(filled, "body"));
	}

	/** A body can be the JSON value {@code null}, so only the name tells if the request has the part. */
	private static RequestPart partOf(FilledRequest filled, String name) {
		if (!filled.parts().containsKey(name)) {
			return new RequestPart.None();
		}
		Object value = filled.parts().get(name);
		return value instanceof FilledRequest.SecretPart ? new RequestPart.Secret() : new RequestPart.Content(value);
	}

}
