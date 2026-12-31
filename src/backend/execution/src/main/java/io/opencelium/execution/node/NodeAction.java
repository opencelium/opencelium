package io.opencelium.execution.node;

import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.IntFunction;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.execution.authentication.AuthenticationRun;
import io.opencelium.execution.authentication.ConnectorParts;
import io.opencelium.execution.authentication.PageStepValues;
import io.opencelium.execution.authentication.Refusal;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.authentication.RunEnd;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.authentication.SentRequest;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.request.FullOutcome;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.script.ScriptRunner;

@Component
public final class NodeAction {

	private final AuthenticationRun run;

	private final RequestClient client;

	private final EvaluationThreads evaluations;

	private final Calculation calculation;

	private final InstantSource clock;

	@Autowired
	public NodeAction(AuthenticationRun run, RequestClient client, EvaluationThreads evaluations,
			Calculation calculation) {
		this(run, client, evaluations, calculation, InstantSource.system());
	}

	public NodeAction(AuthenticationRun run, RequestClient client, EvaluationThreads evaluations,
			Calculation calculation, InstantSource clock) {
		this.run = run;
		this.client = client;
		this.evaluations = evaluations;
		this.calculation = calculation;
		this.clock = clock;
	}

	public NodePreparationResult prepare(NodeInput input) {
		return NodePreparation.of(input);
	}

	/**
	 * Gives no error for a script, and none for a reference or an expression with an incorrect form. The caller must
	 * examine these itself, with {@link PlacedText#allIn} and {@link PlacedScript#inputs}.
	 */
	public List<NodeError> errorsOf(NodeInput input) {
		return switch (prepare(ReadableNode.of(input))) {
			case IncorrectNode incorrect -> incorrect.errors();
			case PreparedNode _ -> List.of();
		};
	}

	/**
	 * Call it inside {@link RunStop#resultBeforeTheStop}: only there, the stop of the run can end a calculation. The
	 * filled node can still ask {@code values} at the send, so the reads of the node must not end before the end of
	 * {@link #send}.
	 */
	public NodeFillResult fill(PreparedNode node, List<Integer> round, RunValues values, Optional<ScriptRunner> scripts) {
		return NodeFill.of(node, round, values, calculation, scripts);
	}

	/** Without a repeat, also when the node has a {@link NodeRetry}. */
	public NodeResult send(FilledNode node, RunKeptValues kept, NodeSecrets secrets, RunStop stop) {
		return send(node, kept, secrets, stop, NodeTries.only1(stop, clock));
	}

	/**
	 * A {@link CancellationException} never comes from the stop of the run, and the request can have gone out before
	 * it. So the caller must not treat the node as not sent.
	 */
	public NodeResult send(FilledNode node, RunKeptValues kept, NodeSecrets secrets, RunStop stop, RunWait wait) {
		return send(node, kept, secrets, stop, new NodeTries(node.retry(), stop, wait, clock));
	}

	private NodeResult send(FilledNode node, RunKeptValues kept, NodeSecrets secrets, RunStop stop, NodeTries tries) {
		return tries.withTheRepeats(switch (node) {
			case FilledRequestNode requestNode -> tries.ofARequest(_ -> sendRequestNode(requestNode, secrets, stop));
			case UnwrittenRequestNode unwritten ->
				tries.ofARequest(afterATry -> sendUnwrittenNode(unwritten, secrets, stop, afterATry));
			case FilledOperationNode operationNode -> sendOperationNode(operationNode, kept, secrets, stop, tries);
			case FilledDividedNode divided -> sendDividedNode(divided, kept, secrets, stop, tries);
		});
	}

	private NodeResult sendDividedNode(FilledDividedNode node, RunKeptValues kept, NodeSecrets secrets, RunStop stop,
			NodeTries tries) {
		DividedList list = node.list();
		return switch (node.node()) {
			case UnwrittenRequestNode unwritten -> inSequence(list, index -> {
				UnwrittenRequestNode part = unwritten.withBody(list.bodyOfRequest(unwritten.fields().body(), index));
				return tries
					.ofARequest(afterATry -> sendUnwrittenNode(part, secrets, stop, index > 0 || afterATry));
			});
			case FilledOperationNode operation -> {
				OperationExecution execution = executionOf(operation, kept, secrets);
				yield inSequence(list, index -> {
					FilledOperationNode part = operation.withBody(list.bodyOfRequest(operation.fields().body(), index));
					OperationNodeRequest request = new OperationNodeRequest(part, execution.parts(), client, evaluations);
					NodeResult result = tries.ofARequest(
							afterATry -> send(part, request, execution, stop, index > 0 || afterATry));
					// The repeat after the status code 401 applies to each request of its own.
					execution.stepValues().nextPage();
					return result;
				});
			}
		};
	}

	/** 1 request after the other, so that no 2 of them are open together. A failed one ends the list. */
	private static NodeResult inSequence(DividedList list, IntFunction<NodeResult> request) {
		for (int index = 0; index < list.numberOfRequests(); index++) {
			switch (request.apply(index)) {
				case NodeResult.Done _ -> {
				}
				// The node has no status code, and the response of 1 request does not show the node.
				case NodeResult.FailedRequest failed -> {
					return failed.withTheEarlierRequests(null, true);
				}
				case NodeResult.Stopped _ -> {
					return new NodeResult.Stopped(null);
				}
				case IncorrectNode incorrect -> {
					return incorrect;
				}
				case NodeResult.Divided _ -> throw new IllegalStateException("1 request of a list has no list of its own.");
			}
		}
		return new NodeResult.Divided(new RequestCounts(0, 0, 0), List.of(), 0);
	}

	private RequestEnd sendUnwrittenNode(UnwrittenRequestNode node, NodeSecrets secrets, RunStop stop,
			boolean afterAnEarlierRequest) {
		Optional<NodeFillResult> filled = stop.resultBeforeTheStop(() -> NodeFill.atTheSend(node, calculation));
		if (filled.isEmpty()) {
			return new RequestEnd.Ended(new NodeResult.Stopped(null));
		}
		return switch (filled.get()) {
			case FilledRequestNode complete -> sendRequestNode(complete, secrets, stop);
			case IncorrectNode incorrect ->
				new RequestEnd.Ended(notSent(node, null, incorrect, afterAnEarlierRequest));
			case DivisibleNode _, FilledDividedNode _ ->
				throw new IllegalStateException("The node " + node.alias() + " has no request after its write.");
		};
	}

	private RequestEnd sendRequestNode(FilledRequestNode node, NodeSecrets secrets, RunStop stop) {
		if (stop.isSet()) {
			return new RequestEnd.Ended(new NodeResult.Stopped(null));
		}
		FullOutcome outcome = client.sendForFullResponse(node.request(), node.limits(), secrets.proxy());
		if (outcome.reason() == null) {
			return new RequestEnd.Ended(new NodeResult.Done(outcome.response(), node.filledRequest()));
		}
		NodeResult failed = new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), null,
				outcome.statusCode(), NodeErrorCode.of(outcome.reason()), messageOf(outcome, node), outcome.response(),
				node.filledRequest());
		return new RequestEnd.Ended(failed, outcome.retryAfter());
	}

	private static String messageOf(FullOutcome outcome, FilledRequestNode node) {
		int timeoutSeconds = (int) node.limits().timeout().toSeconds();
		return outcome.reason() == RequestOutcome.Reason.TIMEOUT && node.hasOwnTimeLimit()
				? RequestMessages.ofTimeLimitOfANode(node.alias(), timeoutSeconds)
				: RequestMessages.ofRequestNode(node.alias(), outcome.reason(), outcome.statusCode(), timeoutSeconds);
	}

	private NodeResult sendOperationNode(FilledOperationNode node, RunKeptValues kept, NodeSecrets secrets,
			RunStop stop, NodeTries tries) {
		OperationExecution execution = executionOf(node, kept, secrets);
		OperationNodeRequest request = new OperationNodeRequest(node, execution.parts(), client, evaluations);
		for (int page = 1;; page++) {
			boolean afterAPage = page > 1;
			RequestEnd end = tries.ofAPage(afterATry -> send(node, request, execution, stop, afterAPage || afterATry));
			switch (end) {
				case RequestEnd.Ended(NodeResult.FailedRequest failed, _) -> {
					return failed.withTheEarlierRequests(request.lastStatusCode(), afterAPage);
				}
				case RequestEnd.Ended(NodeResult result, _) -> {
					return result;
				}
				case RequestEnd.NextPage(ReceivedResponse last) -> {
					if (page >= node.maxPages()) {
						return new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), null, last.statusCode(),
								NodeErrorCode.TOO_MANY_PAGES, RequestMessages.ofTooManyPages(node.alias(), node.maxPages()),
								last, node.filledRequest(), last.statusCode(), true, 0);
					}
					execution.stepValues().nextPage();
				}
			}
		}
	}

	private OperationExecution executionOf(FilledOperationNode node, RunKeptValues kept, NodeSecrets secrets) {
		if (kept == null) {
			throw new IllegalArgumentException("The operation node " + node.alias() + " has no kept values of the run.");
		}
		NodeConnector connector = node.connector();
		return new OperationExecution(
				new ConnectorParts(connector.shared(), secrets::protectedValues, connector.limits(), secrets::proxy),
				kept.forExecution(connector.limits().timeout()), new PageStepValues());
	}

	private RequestEnd send(FilledOperationNode node, OperationNodeRequest request, OperationExecution execution,
			RunStop stop, boolean afterAnEarlierRequest) {
		return endOf(run.run(request, execution.parts(), execution.kept(), execution.stepValues(), stop), request, node,
				afterAnEarlierRequest);
	}

	private static RequestEnd endOf(RunEnd<RequestEnd> end, OperationNodeRequest request, FilledOperationNode node,
			boolean afterAnEarlierRequest) {
		return switch (end) {
			case RunEnd.Last<RequestEnd>(RequestEnd.Ended(IncorrectNode incorrect, _), boolean afterAnotherOne) ->
				new RequestEnd.Ended(notSent(node, null, incorrect, afterAnEarlierRequest || afterAnotherOne));
			case RunEnd.Last<RequestEnd>(RequestEnd ofTheRequest, _) -> ofTheRequest;
			case RunEnd.FailedStep<RequestEnd>(SentRequest step) ->
				new RequestEnd.Ended(new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), step.stepId(),
						step.statusCode(), NodeErrorCode.of(step.reason()),
						RequestMessages.ofStepOfANode(step, (int) node.connector().limits().timeout().toSeconds()), null,
						node.filledRequest()));
			case RunEnd.Refused<RequestEnd>(String stepId, Refusal reason, boolean afterAnotherOne) -> {
				NodeErrors errors = new NodeErrors(node.alias(), node.path(), node.round());
				// Always a step: the address of the node itself is an accepted one since the fill.
				errors.stepThatCannotGoOut(stepId, reason);
				yield new RequestEnd.Ended(notSent(node, stepId, new IncorrectNode(errors.list()),
						afterAnEarlierRequest || afterAnotherOne));
			}
			case RunEnd.Stopped<RequestEnd> _ ->
				new RequestEnd.Ended(new NodeResult.Stopped(request.lastStatusCode()));
		};
	}

	/**
	 * The node itself is incorrect only when no other request went out, because a request can have an effect in the
	 * external system.
	 */
	private static NodeResult notSent(FilledNode node, String stepId, IncorrectNode incorrect,
			boolean afterAnotherOne) {
		if (!afterAnotherOne) {
			return incorrect;
		}
		NodeError first = incorrect.errors().getFirst();
		return new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), stepId, null, first.code(),
				first.message(), null, node.filledRequest());
	}

	private record OperationExecution(ConnectorParts parts, KeptValues kept, PageStepValues stepValues) {

	}

}
