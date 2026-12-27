package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.workflow.OnError;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.NodeRequest;
import io.opencelium.execution.data.RequestPart;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.FilledNode;
import io.opencelium.execution.node.FilledRequest;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeFillResult;
import io.opencelium.execution.node.NodeResult;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.script.ScriptRunner;

/**
 * Executes the {@code request} nodes and the {@code operation} nodes of 1 run for its flow: it fills a node with the values
 * of the run and with the results of its scripts, and sends it. When the node is done, the execution data of the run gets
 * the values that later nodes read. It also gets them when the request of the node fails and the run continues after it.
 * Each other error of a node ends the run, so no later node reads its values and the execution data does not get them. The
 * same applies to a node that the stop of the run ends, in the fill or between 2 of its requests.
 */
final class RequestNodes implements NodeExecution {

	/** The flow executes no LOOP, so each node is outside a LOOP. */
	static final List<Integer> NO_ROUND = List.of();

	private final NodeAction action;

	private final Map<String, ReadyNode> nodes;

	private final Optional<ScriptRunner> scripts;

	private final ExecutionData data;

	private final RunStop stop;

	/**
	 * @param nodes   each node of the workflow after its preparation, by its alias
	 * @param scripts runs the scripts of the run; empty when the workflow has no script
	 * @param data    the values of the run, which the caller closes at the end of the run
	 * @param stop    the stop of the run
	 */
	RequestNodes(NodeAction action, Map<String, ReadyNode> nodes, Optional<ScriptRunner> scripts, ExecutionData data,
			RunStop stop) {
		this.action = action;
		this.nodes = nodes;
		this.scripts = scripts;
		this.data = data;
		this.stop = stop;
	}

	@Override
	public NodeOutcome execute(String alias) {
		ReadyNode node = nodes.get(alias);
		Optional<NodeFillResult> filled = stop
			.resultBeforeTheStop(() -> action.fill(node.prepared(), NO_ROUND, data.viewOf(alias, NO_ROUND), scripts));
		if (filled.isEmpty()) {
			return new NodeOutcome.Stopped(null);
		}
		return switch (filled.get()) {
			case FilledNode complete -> send(complete, node);
			case IncorrectNode incorrect -> outcomeOf(incorrect);
		};
	}

	private NodeOutcome send(FilledNode filled, ReadyNode node) {
		return switch (action.send(filled, node.keptValues(), node.secrets(), stop)) {
			case NodeResult.Done(ReceivedResponse response, FilledRequest request) -> {
				data.nodeEnded(filled.alias(), NO_ROUND, requestOf(request), response);
				yield new NodeOutcome.Done(response.statusCode());
			}
			case NodeResult.FailedRequest failed -> outcomeOf(failed, node.onError());
			case NodeResult.Stopped(Integer lastStatusCode) -> new NodeOutcome.Stopped(lastStatusCode);
			case IncorrectNode incorrect -> outcomeOf(incorrect);
		};
	}

	/** The node and its error can have 2 status codes, for example when an authentication step fails after a page of a list. */
	private NodeOutcome outcomeOf(NodeResult.FailedRequest failed, OnError onError) {
		ReportedError error = new ReportedError(failed.alias(), failed.path(), failed.code().text(), null, null,
				failed.step(), failed.statusCode(), null, failed.message());
		return switch (onError) {
			case STOP -> new NodeOutcome.Failed(failed.lastStatusCode(), List.of(error));
			case CONTINUE -> {
				keepForTheLaterNodes(failed);
				yield new NodeOutcome.FailedAndContinues(failed.lastStatusCode(), error);
			}
		};
	}

	private void keepForTheLaterNodes(NodeResult.FailedRequest failed) {
		NodeRequest request = requestOf(failed.filledRequest());
		failed.readableResponse()
			.ifPresentOrElse(response -> data.nodeFailedWithResponse(failed.alias(), NO_ROUND, request, response),
					() -> data.nodeEndedWithoutResponse(failed.alias(), NO_ROUND, request));
	}

	/** The engine sent no request, so the node has no status code. A script node never sends one. */
	static NodeOutcome outcomeOf(IncorrectNode incorrect) {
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
