package io.opencelium.execution.node;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.authentication.ConnectorParts;
import io.opencelium.execution.authentication.LastRequest;
import io.opencelium.execution.authentication.RequestFactsReader;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.paging.PageResult;
import io.opencelium.execution.paging.PagedResponse;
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
 * The request of 1 {@code operation} node in 1 execution, which goes out after the authentication steps. For an operation
 * with a pagination, each send is the request for 1 page: the object asks for the same page again until the external system
 * gives it, and then for the next page. The values of the protected items and of the step items stay in no field of the
 * object, except in the start value and in the URLs of a list, when the node has such a placeholder there.
 */
final class OperationNodeRequest implements LastRequest<RequestEnd> {

	private final PreparedOperationNode node;

	private final List<Integer> round;

	private final ConnectorParts connector;

	private final RequestClient client;

	private final EvaluationThreads evaluations;

	/** The pages until now; {@code null} before the first one, and for an operation without a pagination. */
	private PagedResponse pages;

	/** The JSON value of the target of the pagination in the request of the current page; {@code null} for none. */
	private Object pageValue;

	/** The field that has {@link #pageValue} when a page gave it; {@code null} for each other value. */
	private NodeField cursorField;

	/** The URL of the current page when the page before gave it; {@code null} when the request has the URL of the node. */
	private URI pageUrl;

	/** The size limit of a response body is for all pages together. */
	private long remainingBodyBytes;

	/**
	 * @param node        the prepared node
	 * @param round       the current rounds of the LOOPs around the node
	 * @param connector   the values, the limits and the proxy of the connector in this execution
	 * @param client      sends the request
	 * @param evaluations evaluate the error conditions and the paths of the pagination
	 */
	OperationNodeRequest(PreparedOperationNode node, List<Integer> round, ConnectorParts connector,
			RequestClient client, EvaluationThreads evaluations) {
		this.node = node;
		this.round = round;
		this.connector = connector;
		this.client = client;
		this.evaluations = evaluations;
		this.remainingBodyBytes = node.limits().maxResponseBytes();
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
	public Result<RequestEnd> send(StepItemValues stepValues) {
		NodeErrors errors = new NodeErrors(node.alias(), node.path(), cursorField);
		Optional<PreparedRequest> request = requestWith(stepValues, errors);
		if (request.isEmpty()) {
			return new Result<>(new RequestEnd.Ended(new IncorrectNode(errors.list())), Answer.NOT_SENT);
		}
		RequestLimits limits = new RequestLimits(connector.limits().timeout(), connector.limits().tlsCertificateCheck(),
				remainingBodyBytes);
		FullOutcome outcome = client.sendForFullResponse(request.get(), limits, connector.proxy().get());
		return new Result<>(endOf(outcome, request.get().uri()), Answer.of(outcome.reason(), outcome.statusCode()));
	}

	/**
	 * Reads the protected values and makes the request. Only this method has all the protected values: while the request
	 * waits for its response, only the ones that it sends stay in the memory. The order of the calls is the order of the
	 * errors. Each request with the URL of the node compares its address with the one of the node, also the request for a
	 * next page and a repeat, because new values of the authentication steps can move the address. The URL that a page
	 * gives already has this address.
	 */
	private Optional<PreparedRequest> requestWith(StepItemValues stepValues, NodeErrors errors) {
		ItemValues values = new ItemValues(node.connector().config(), connector.publicValues(),
				connector.protectedValues().get(), stepValues.values());
		FixedFields fields = node.fields();
		NodeTexts texts = NodeTexts.ofASend(fields.placeholders(), values, errors);
		Optional<String> method = NodeRequestWriter.method(fields, errors);
		Optional<RequestNodeUrl> url = pageUrl == null ? NodeUrl.ofASend(fields, node.address(), values, errors)
				: Optional.of(RequestNodeUrl.ofAPage(pageUrl));
		return new NodeRequestWriter(fieldsOfThePage(texts, errors), texts, errors).request(method, url);
	}

	/** @return the fields of the node, with the value of the page or without the parts that the URL of the page replaces */
	private FixedFields fieldsOfThePage(NodeTexts texts, NodeErrors errors) {
		FixedFields fields = node.fields();
		if (pageUrl != null) {
			return fields.withoutUrlParameters();
		}
		if (pages == null) {
			// Also for a repeat of the first page, because new authentication steps can give another start value.
			pageValue = fields.pagination().map(pagination -> pagination.startIn(fields, texts, errors)).orElse(null);
		}
		return pageValue == null ? fields
				: fields.pageTarget().orElseThrow().with(fields, fields.placeholders().escapedIn(pageValue));
	}

	private RequestEnd endOf(FullOutcome outcome, URI url) {
		if (outcome.reason() != null) {
			return failed(outcome.reason(), List.of(), outcome.statusCode(), outcome.response());
		}
		if (node.connector().operation() == null) {
			return new RequestEnd.Ended(new NodeResult.Done(outcome.response()));
		}
		return node.fields()
			.pagination()
			.map(pagination -> endOfPage(outcome.response(), outcome.bodyBytes(), url, pagination))
			.orElseGet(() -> endOf(outcome.response()));
	}

	private RequestEnd endOf(ReceivedResponse response) {
		return switch (evaluations.conditions(node.connector().operation().responses(), response, node.limits())) {
			case ConditionsResult.DoesNotApply _ -> new RequestEnd.Ended(new NodeResult.Done(response));
			case ConditionsResult.Applies applies -> failed(applies, response);
			case ConditionsResult.AboveLimit _ -> endedBy(response, NodeErrorCode.ABOVE_LIMIT,
					RequestMessages.ofUnreadableResponse(node.alias()));
		};
	}

	/** @param url the URL of the request that gave the page */
	private RequestEnd endOfPage(ReceivedResponse page, long bodyBytes, URI url, NodePagination pagination) {
		remainingBodyBytes -= bodyBytes;
		if (pages == null) {
			pages = pagination.list(node, pageValue, url, evaluations);
		}
		String alias = node.alias();
		return switch (pages.add(page)) {
			case PageResult.Next(long number) -> {
				pageValue = new PageNumber(number, pageValue instanceof String).json();
				yield new RequestEnd.NextPage(page);
			}
			case PageResult.NextCursor(Object cursor) -> {
				pageValue = cursor;
				cursorField = pagination.target().map(target -> target.fieldIn(node.fields())).orElseThrow();
				yield new RequestEnd.NextPage(page);
			}
			case PageResult.NextUrl(URI next) -> {
				pageUrl = next;
				yield new RequestEnd.NextPage(page);
			}
			case PageResult.Last(ReceivedResponse all) -> new RequestEnd.Ended(new NodeResult.Done(all));
			case PageResult.ConditionApplies(ConditionsResult.Applies applies) -> failed(applies, page);
			case PageResult.AboveLimit _ ->
				endedBy(page, NodeErrorCode.ABOVE_LIMIT, RequestMessages.ofPageAboveALimit(alias));
			case PageResult.UnknownFormat _ ->
				endedBy(page, NodeErrorCode.UNKNOWN_FORMAT, RequestMessages.ofPageWithoutJson(alias));
			case PageResult.RepeatedPage _ ->
				endedBy(page, NodeErrorCode.REPEATED_PAGE, RequestMessages.ofARepeatedPage(alias));
			case PageResult.AnotherAddress _ ->
				endedBy(page, NodeErrorCode.NEXT_ADDRESS, RequestMessages.ofAnotherNextAddress(alias));
			// The request for the next page did not go out, as with a cursor that its target does not accept.
			case PageResult.TooLongValue _ -> new RequestEnd.Ended(new NodeResult.FailedRequest(alias, round, node.path(),
					null, null, NodeErrorCode.INCORRECT_VALUE, RequestMessages.ofAnIncorrectNextValue(alias), null));
		};
	}

	/** @param response a {@code 2XX} response that ends the execution without a result */
	private RequestEnd endedBy(ReceivedResponse response, NodeErrorCode code, String message) {
		return new RequestEnd.Ended(new NodeResult.FailedRequest(node.alias(), round, node.path(), null,
				response.statusCode(), code, message, response));
	}

	private RequestEnd failed(ConditionsResult.Applies conditions, ReceivedResponse response) {
		return failed(RequestOutcome.Reason.ERROR_CONDITION, conditions.paths(), response.statusCode(), response);
	}

	/** @param paths the path of each error condition for the status code, for a message about them */
	private RequestEnd failed(RequestOutcome.Reason reason, List<String> paths, Integer statusCode,
			ReceivedResponse response) {
		List<String> items = RequestFactsReader.itemsOf(node.itemNames(), node.connector().config());
		String message = RequestMessages.ofOperationNode(node.alias(), reason, statusCode, items, paths,
				(int) connector.limits().timeout().toSeconds());
		return new RequestEnd.Ended(new NodeResult.FailedRequest(node.alias(), round, node.path(), null, statusCode,
				NodeErrorCode.of(reason), message, response));
	}

}
