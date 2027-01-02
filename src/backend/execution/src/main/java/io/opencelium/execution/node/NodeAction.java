package io.opencelium.execution.node;

import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.execution.authentication.AuthenticationRun;
import io.opencelium.execution.authentication.ConnectorParts;
import io.opencelium.execution.authentication.PageStepValues;
import io.opencelium.execution.authentication.Refusal;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.authentication.RequestTurn;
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

	/** {@code null} outside a run. */
	private final @Nullable OpenRequests openRequests;

	@Autowired
	public NodeAction(AuthenticationRun run, RequestClient client, EvaluationThreads evaluations,
			Calculation calculation) {
		this(run, client, evaluations, calculation, InstantSource.system());
	}

	public NodeAction(AuthenticationRun run, RequestClient client, EvaluationThreads evaluations,
			Calculation calculation, InstantSource clock) {
		this(run, client, evaluations, calculation, clock, null);
	}

	private NodeAction(AuthenticationRun run, RequestClient client, EvaluationThreads evaluations,
			Calculation calculation, InstantSource clock, @Nullable OpenRequests openRequests) {
		this.run = run;
		this.client = client;
		this.evaluations = evaluations;
		this.calculation = calculation;
		this.clock = clock;
		this.openRequests = openRequests;
	}

	/** The action of 1 run: it saves each of its open requests in {@code openRequests}. */
	public NodeAction savingOpenRequestsIn(OpenRequests openRequests) {
		return new NodeAction(run, client, evaluations, calculation, clock, openRequests);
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
	 * {@link #send}. The node asks {@code elements} only for a description of 1 element.
	 */
	public NodeFillResult fill(PreparedNode node, List<Integer> round, RunValues values, ElementValues elements,
			Optional<ScriptRunner> scripts) {
		CalculatedValues calculated = openRequests == null ? null
				: CalculatedValues.of(node, () -> openRequests.calculatedValuesOf(node.alias(), round));
		NodeFillResult filled = NodeFill.of(node, round, values, elements, calculation, scripts, calculated);
		if (calculated != null && filled instanceof FilledNode complete) {
			calculated.newText()
				.ifPresent(text -> openRequests.calculated(node.alias(), round, text,
						complete instanceof FilledDividedNode divided ? divided.parts().size() : null));
		}
		return filled;
	}

	/**
	 * A {@link CancellationException} never comes from the stop of the run, and the request can have gone out before
	 * it. So the caller must not treat the node as not sent. A {@code request} node asks for no turn.
	 */
	public NodeResult send(FilledNode node, RunKeptValues kept, NodeSecrets secrets, RunStop stop, RunWait wait,
			RequestTurn turn, RequestResults results) {
		NodeProgress earlier = openRequests == null ? NodeProgress.NONE
				: openRequests.progressOf(node.alias(), node.round());
		OpenRequest open = new OpenRequest(openRequests, node.alias(), node.round(),
				node.isDivided() ? null : node.filledRequest());
		NodeTries tries = new NodeTries(node, stop, wait, clock, open, earlier);
		return tries.withTheRepeats(switch (node) {
			case FilledRequestNode requestNode ->
				tries.ofARequest(_ -> sendRequestNode(requestNode, secrets, stop, open));
			case UnwrittenRequestNode unwritten ->
				tries.ofARequest(afterATry -> sendUnwrittenNode(unwritten, secrets, stop, open, afterATry));
			case FilledOperationNode operationNode -> sendOperationNode(operationNode,
					executionOf(operationNode, kept, secrets, turn), stop, tries, open);
			case FilledDividedNode divided -> sendDividedNode(divided, kept, secrets, stop, turn, tries,
					new DividedRequests(divided, stop, results, earlier.requests(),
							(requests, number) -> open.requestOfAListEnded(number, requests, tries.repeats())),
					open);
		});
	}

	private NodeResult sendDividedNode(FilledDividedNode node, RunKeptValues kept, NodeSecrets secrets, RunStop stop,
			RequestTurn turn, NodeTries tries, DividedRequests requests, OpenRequest open) {
		return switch (node.node()) {
			case UnwrittenRequestNode unwritten -> requests.send((body, wentOut) -> {
				UnwrittenRequestNode part = unwritten.withBody(body);
				return tries.ofARequest(afterATry -> sendUnwrittenNode(part, secrets, stop, open, wentOut || afterATry));
			});
			case FilledOperationNode operation -> {
				OperationExecution execution = executionOf(operation, kept, secrets, turn);
				yield requests.send((body, wentOut) -> {
					FilledOperationNode part = operation.withBody(body);
					OperationNodeRequest request = new OperationNodeRequest(part, execution.parts(), client, evaluations,
							open);
					NodeResult result = tries
						.ofARequest(afterATry -> send(part, request, execution, stop, wentOut || afterATry));
					// The repeat after the status code 401 applies to each request of its own.
					execution.stepValues().nextPage();
					return result;
				});
			}
		};
	}

	private RequestEnd sendUnwrittenNode(UnwrittenRequestNode node, NodeSecrets secrets, RunStop stop,
			OpenRequest open, boolean afterAnEarlierRequest) {
		Optional<NodeFillResult> filled = stop.resultBeforeTheStop(() -> NodeFill.atTheSend(node, calculation));
		if (filled.isEmpty()) {
			return new RequestEnd.Ended(new NodeResult.Stopped(null));
		}
		return switch (filled.get()) {
			case FilledRequestNode complete -> sendRequestNode(complete, secrets, stop, open);
			case IncorrectNode incorrect ->
				new RequestEnd.Ended(notSent(node, null, incorrect, afterAnEarlierRequest));
			case DivisibleNode _, FilledDividedNode _ ->
				throw new IllegalStateException("The node " + node.alias() + " has no request after its write.");
		};
	}

	private RequestEnd sendRequestNode(FilledRequestNode node, NodeSecrets secrets, RunStop stop, OpenRequest open) {
		if (stop.isSet() || !open.goesOut(node.request())) {
			return new RequestEnd.Ended(new NodeResult.Stopped(null));
		}
		FullOutcome outcome = client.sendForFullResponse(node.request(), node.limits(), secrets.proxy());
		if (outcome.reason() == null) {
			return new RequestEnd.Ended(new NodeResult.Done(outcome.response(), node.filledRequest()));
		}
		NodeResult failed = new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), null,
				outcome.statusCode(), NodeErrorCode.of(outcome.reason()), messageOf(outcome, node), outcome.response(),
				node.filledRequest());
		return new RequestEnd.Ended(failed, outcome.retryAfter(), false);
	}

	private static String messageOf(FullOutcome outcome, FilledRequestNode node) {
		int timeoutSeconds = (int) node.limits().timeout().toSeconds();
		return outcome.reason() == RequestOutcome.Reason.TIMEOUT && node.hasOwnTimeLimit()
				? RequestMessages.ofTimeLimitOfANode(node.alias(), timeoutSeconds)
				: RequestMessages.ofRequestNode(node.alias(), outcome.reason(), outcome.statusCode(), timeoutSeconds);
	}

	private NodeResult sendOperationNode(FilledOperationNode node, OperationExecution execution, RunStop stop,
			NodeTries tries, OpenRequest open) {
		OperationNodeRequest request = new OperationNodeRequest(node, execution.parts(), client, evaluations, open);
		for (int page = 1;; page++) {
			boolean afterAPage = page > 1;
			RequestEnd end = tries.ofAPage(afterATry -> send(node, request, execution, stop, afterAPage || afterATry));
			switch (end) {
				case RequestEnd.Ended(NodeResult.FailedRequest failed, _, _) -> {
					// Without a response in this process, only the failure of the earlier one has the status code.
					Integer statusCode = request.lastStatusCode() == null ? failed.lastStatusCode()
							: request.lastStatusCode();
					return failed.withTheEarlierRequests(statusCode, afterAPage);
				}
				case RequestEnd.Ended(NodeResult result, _, _) -> {
					return result;
				}
				case RequestEnd.NextPage(ReceivedResponse last) -> {
					if (page >= node.maxPages()) {
						return new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), null, last.statusCode(),
								NodeErrorCode.TOO_MANY_PAGES, RequestMessages.ofTooManyPages(node.alias(), node.maxPages()),
								last, node.filledRequest(), last.statusCode(), true, 0);
					}
					execution.stepValues().nextPage();
					open.keepTheMark();
				}
			}
		}
	}

	private OperationExecution executionOf(FilledOperationNode node, RunKeptValues kept, NodeSecrets secrets,
			RequestTurn turn) {
		if (kept == null) {
			throw new IllegalArgumentException("The operation node " + node.alias() + " has no kept values of the run.");
		}
		NodeConnector connector = node.connector();
		return new OperationExecution(
				new ConnectorParts(connector.shared(), secrets::protectedValues, connector.limits(), secrets::proxy),
				kept.forExecution(connector.limits().timeout()), new PageStepValues(), turn);
	}

	private RequestEnd send(FilledOperationNode node, OperationNodeRequest request, OperationExecution execution,
			RunStop stop, boolean afterAnEarlierRequest) {
		RunEnd<RequestEnd> end = run.run(request, execution.parts(), execution.kept(), execution.stepValues(), stop,
				execution.turn());
		return endOf(end, request, node, afterAnEarlierRequest);
	}

	private static RequestEnd endOf(RunEnd<RequestEnd> end, OperationNodeRequest request, FilledOperationNode node,
			boolean afterAnEarlierRequest) {
		return switch (end) {
			case RunEnd.Last<RequestEnd>(RequestEnd.Ended(IncorrectNode incorrect, _, _), boolean afterAnotherOne) ->
				new RequestEnd.Ended(notSent(node, null, incorrect, afterAnEarlierRequest || afterAnotherOne));
			case RunEnd.Last<RequestEnd>(RequestEnd ofTheRequest, _) -> ofTheRequest;
			// The time of the header only makes the wait of the connector, and not the wait before a next try.
			case RunEnd.FailedStep<RequestEnd>(SentRequest step, boolean refused) -> new RequestEnd.Ended(
					new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), step.stepId(), step.statusCode(),
							NodeErrorCode.of(step.reason()), messageOf(step, refused, node), null, node.filledRequest()),
					null, refused);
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

	private static String messageOf(SentRequest step, boolean refused, FilledOperationNode node) {
		return refused ? RequestMessages.ofARefusedStepOfANode(step)
				: RequestMessages.ofStepOfANode(step, (int) node.connector().limits().timeout().toSeconds());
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

	private record OperationExecution(ConnectorParts parts, KeptValues kept, PageStepValues stepValues,
			RequestTurn turn) {

	}

}
