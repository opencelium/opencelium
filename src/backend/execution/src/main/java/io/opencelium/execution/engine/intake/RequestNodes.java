package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;
import java.util.Optional;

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
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.request.RequestProxy;

/**
 * Executes the {@code request} nodes of 1 run for its flow: it fills a node with the values of the run and sends it. When
 * the node is done, the execution data of the run gets the values that later nodes read. A node with an error ends the run,
 * so no later node reads its values and the execution data does not get them.
 */
final class RequestNodes implements NodeExecution {

	/** The flow executes no LOOP, so each node is outside a LOOP. */
	private static final List<Integer> NO_ROUND = List.of();

	private static final NodeSecrets NO_SECRETS = new WithoutSecrets();

	private final NodeAction action;

	private final Map<String, PreparedNode> nodes;

	private final ExecutionData data;

	/**
	 * @param nodes each node of the workflow after its preparation, by its alias
	 * @param data  the values of the run, which the caller closes at the end of the run
	 */
	RequestNodes(NodeAction action, Map<String, PreparedNode> nodes, ExecutionData data) {
		this.action = action;
		this.nodes = nodes;
		this.data = data;
	}

	@Override
	public NodeOutcome execute(String alias) {
		return switch (action.fill(nodes.get(alias), NO_ROUND, data.viewOf(alias, NO_ROUND))) {
			case FilledNode filled -> send(filled);
			case IncorrectNode incorrect -> outcomeOf(incorrect);
		};
	}

	/** A {@code request} node has no connector, so it has no kept values of authentication steps. */
	private NodeOutcome send(FilledNode node) {
		return switch (action.send(node, null, NO_SECRETS)) {
			case NodeResult.Done(ReceivedResponse response, FilledRequest request) -> {
				data.nodeEnded(node.alias(), NO_ROUND, requestOf(request), response);
				yield new NodeOutcome.Done(response.statusCode());
			}
			case NodeResult.FailedRequest failed -> new NodeOutcome.Failed(failed.statusCode(),
					List.of(new ReportedError(failed.alias(), failed.path(), failed.code().text(), null, null,
							failed.statusCode(), null, failed.message())));
			case IncorrectNode incorrect -> outcomeOf(incorrect);
		};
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

	/**
	 * The secrets of a node without a connector. This class gives no global proxy yet. No request goes past a global proxy:
	 * {@link RunExecution} executes no run whose job message has one. That check can go away only together with a real answer
	 * of {@link #proxy()} here.
	 */
	private static final class WithoutSecrets implements NodeSecrets {

		@Override
		public Map<String, String> protectedValues() {
			return Map.of();
		}

		/** Each request goes out without a proxy, because the tenant of the run had no global proxy at the start. */
		@Override
		public Optional<RequestProxy> proxy() {
			return Optional.empty();
		}

	}

}
