package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.authentication.ConnectorParts;
import io.opencelium.execution.authentication.LastRequest;
import io.opencelium.execution.authentication.RequestFactsReader;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.path.ConditionsResult;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.request.FullOutcome;
import io.opencelium.execution.request.ItemValues;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestNodeUrl;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.StepItemValues;

/**
 * The request of 1 {@code operation} node in 1 execution, which goes out after the authentication steps. The values of the
 * items stay in no field of the object.
 */
final class OperationNodeRequest implements LastRequest<NodeResult> {

	private final PreparedOperationNode node;

	private final List<Integer> round;

	private final ConnectorParts connector;

	private final RequestClient client;

	private final EvaluationThreads evaluations;

	/**
	 * @param node        the prepared node
	 * @param round       the current rounds of the LOOPs around the node
	 * @param connector   the values, the limits and the proxy of the connector in this execution
	 * @param client      sends the request
	 * @param evaluations evaluate the error conditions
	 */
	OperationNodeRequest(PreparedOperationNode node, List<Integer> round, ConnectorParts connector,
			RequestClient client, EvaluationThreads evaluations) {
		this.node = node;
		this.round = round;
		this.connector = connector;
		this.client = client;
		this.evaluations = evaluations;
	}

	@Override
	public Set<String> itemNames() {
		return node.itemNames();
	}

	@Override
	public Optional<RequestAddress> address() {
		return Optional.of(node.address());
	}

	@Override
	public Result<NodeResult> send(StepItemValues stepValues) {
		NodeErrors errors = new NodeErrors(node.alias(), node.path());
		Optional<PreparedRequest> request = requestWith(stepValues, errors);
		if (request.isEmpty()) {
			return new Result<>(new IncorrectNode(errors.list()), Answer.NOT_SENT);
		}
		RequestLimits limits = new RequestLimits(connector.limits().timeout(), connector.limits().tlsCertificateCheck(),
				node.limits().maxResponseBytes());
		FullOutcome outcome = client.sendForFullResponse(request.get(), limits, connector.proxy().get());
		return new Result<>(resultOf(outcome), Answer.of(outcome.reason(), outcome.statusCode()));
	}

	/**
	 * Reads the protected values and makes the request. Only this method has all the protected values: while the request
	 * waits for its response, only the ones that it sends stay in the memory. The order of the calls is the order of the
	 * errors.
	 */
	private Optional<PreparedRequest> requestWith(StepItemValues stepValues, NodeErrors errors) {
		ItemValues values = new ItemValues(node.connector().config(), connector.publicValues(),
				connector.protectedValues().get(), stepValues.values());
		FixedFields fields = node.fields();
		NodeRequestWriter writer = new NodeRequestWriter(fields,
				NodeTexts.ofASend(fields.placeholders(), values, errors), errors);
		Optional<String> method = writer.method();
		Optional<RequestNodeUrl> url = fields.urlText()
			.flatMap(text -> NodeUrl.ofASend(text, node.address(), values, errors));
		return writer.request(method, url);
	}

	private NodeResult resultOf(FullOutcome outcome) {
		if (outcome.reason() != null) {
			return failed(outcome.reason(), List.of(), outcome.statusCode(), outcome.response());
		}
		ReceivedResponse response = outcome.response();
		if (node.connector().operation() == null) {
			return new NodeResult.Done(response);
		}
		return switch (evaluations.conditions(node.connector().operation().responses(), response, node.limits())) {
			case ConditionsResult.DoesNotApply _ -> new NodeResult.Done(response);
			case ConditionsResult.Applies applies -> failed(RequestOutcome.Reason.ERROR_CONDITION, applies.paths(),
					outcome.statusCode(), response);
			case ConditionsResult.AboveLimit _ -> new NodeResult.FailedRequest(node.alias(), round, node.path(), null,
					outcome.statusCode(), NodeErrorCode.ABOVE_LIMIT, RequestMessages.ofUnreadableResponse(node.alias()),
					response);
		};
	}

	/** @param paths the path of each error condition for the status code, for a message about them */
	private NodeResult failed(RequestOutcome.Reason reason, List<String> paths, Integer statusCode,
			ReceivedResponse response) {
		List<String> items = RequestFactsReader.itemsOf(node.itemNames(), node.connector().config());
		String message = RequestMessages.ofOperationNode(node.alias(), reason, statusCode, items, paths,
				(int) connector.limits().timeout().toSeconds());
		return new NodeResult.FailedRequest(node.alias(), round, node.path(), null, statusCode,
				NodeErrorCode.of(reason), message, response);
	}

}
