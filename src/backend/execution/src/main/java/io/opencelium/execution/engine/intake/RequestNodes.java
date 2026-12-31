package io.opencelium.execution.engine.intake;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.workflow.OnError;
import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.NodeRequest;
import io.opencelium.execution.data.RequestPart;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.NodeOutcome;
import io.opencelium.execution.node.FailedPart;
import io.opencelium.execution.node.FilledNode;
import io.opencelium.execution.node.FilledRequest;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeFillResult;
import io.opencelium.execution.node.NodeResult;
import io.opencelium.execution.node.RequestResults;
import io.opencelium.execution.node.RunWait;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.script.ScriptRunner;

final class RequestNodes implements NodeExecution {

	private final NodeAction action;

	private final Map<String, ReadyNode> nodes;

	private final Optional<ScriptRunner> scripts;

	private final ExecutionData data;

	private final RunStop stop;

	RequestNodes(NodeAction action, Map<String, ReadyNode> nodes, Optional<ScriptRunner> scripts, ExecutionData data,
			RunStop stop) {
		this.action = action;
		this.nodes = nodes;
		this.scripts = scripts;
		this.data = data;
		this.stop = stop;
	}

	@Override
	public NodeOutcome execute(String alias, List<Integer> rounds, RunWait wait, RequestTurn turn) {
		ReadyNode node = nodes.get(alias);
		Optional<NodeFillResult> filled = stop
			.resultBeforeTheStop(() -> action.fill(node.prepared(), rounds, data.viewOf(alias, rounds),
					() -> data.elementsOf(alias, rounds), scripts));
		if (filled.isEmpty()) {
			return new NodeOutcome.Stopped(null);
		}
		return switch (filled.get()) {
			case FilledNode complete -> send(complete, node, rounds, wait, turn);
			case IncorrectNode incorrect -> outcomeOf(incorrect);
		};
	}

	private NodeOutcome send(FilledNode filled, ReadyNode node, List<Integer> rounds, RunWait wait, RequestTurn turn) {
		RequestResults results = (number, request, response, failed) -> data.requestEnded(filled.alias(), rounds,
				number, requestOf(request), response, failed);
		return switch (action.send(filled, node.keptValues(), node.secrets(), stop, wait, turn, results)) {
			case NodeResult.Done(ReceivedResponse response, FilledRequest request, int repeats) -> {
				data.nodeEnded(filled.alias(), rounds, requestOf(request), response);
				yield new NodeOutcome.Done(response.statusCode(), repeats);
			}
			case NodeResult.Divided divided -> outcomeOf(divided, filled.alias(), node.onError(), rounds);
			case NodeResult.FailedRequest failed -> outcomeOf(failed, node.onError(), rounds);
			case NodeResult.Stopped(Integer lastStatusCode, int repeats, RequestCounts requests) ->
				new NodeOutcome.Stopped(lastStatusCode, repeats, requests);
			case IncorrectNode incorrect -> outcomeOf(incorrect);
		};
	}

	/** The data already has the result of each request, so the end of the node adds only their number. */
	private NodeOutcome outcomeOf(NodeResult.Divided divided, String alias, OnError onError, List<Integer> rounds) {
		RequestCounts requests = divided.requests();
		// Not the total: a failure can prevent the next requests, and they have no result.
		int ended = requests.done() + requests.failed();
		if (requests.failed() == 0) {
			data.dividedNodeEnded(alias, rounds, ended, false);
			return new NodeOutcome.Done(null, divided.repeats(), requests);
		}
		List<ReportedError> errors = divided.errors().stream().map(part -> errorOf(alias, part)).toList();
		return switch (onError) {
			case STOP -> new NodeOutcome.Failed(null, errors, divided.repeats(), requests);
			case CONTINUE -> {
				data.dividedNodeEnded(alias, rounds, ended, true);
				yield new NodeOutcome.FailedAndContinues(null, errors, divided.repeats(), requests);
			}
		};
	}

	private static ReportedError errorOf(String alias, FailedPart part) {
		return new ReportedError(alias, part.path(), part.code().text(), null, null, null, null, part.step(),
				part.statusCode(), null, part.message(), List.of(), part.request(), part.element());
	}

	/**
	 * The node and its error can have 2 status codes, for example when an authentication step fails after a page of a
	 * list.
	 */
	private NodeOutcome outcomeOf(NodeResult.FailedRequest failed, OnError onError, List<Integer> rounds) {
		ReportedError error = new ReportedError(failed.alias(), failed.path(), failed.code().text(), null, null,
				failed.step(), failed.statusCode(), null, failed.message());
		return switch (onError) {
			case STOP -> new NodeOutcome.Failed(failed.lastStatusCode(), List.of(error), failed.repeats());
			case CONTINUE -> {
				keepForTheLaterNodes(failed, rounds);
				yield new NodeOutcome.FailedAndContinues(failed.lastStatusCode(), error, failed.repeats());
			}
		};
	}

	private void keepForTheLaterNodes(NodeResult.FailedRequest failed, List<Integer> rounds) {
		NodeRequest request = requestOf(failed.filledRequest());
		failed.readableResponse()
			.ifPresentOrElse(response -> data.nodeFailedWithResponse(failed.alias(), rounds, request, response),
					() -> data.nodeEndedWithoutResponse(failed.alias(), rounds, request));
	}

	static NodeOutcome outcomeOf(IncorrectNode incorrect) {
		return new NodeOutcome.Failed(null, incorrect.errors().stream().map(PartErrors::of).toList());
	}

	private static NodeRequest requestOf(FilledRequest filled) {
		return new NodeRequest(partOf(filled, "path"), partOf(filled, "query"), partOf(filled, "header"),
				partOf(filled, "body"));
	}

	private static RequestPart partOf(FilledRequest filled, String name) {
		// Not a check for null, because a body can be the JSON value null.
		if (!filled.parts().containsKey(name)) {
			return new RequestPart.None();
		}
		Object value = filled.parts().get(name);
		return value instanceof FilledRequest.SecretPart ? new RequestPart.Secret() : new RequestPart.Content(value);
	}

}
