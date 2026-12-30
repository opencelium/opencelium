package io.opencelium.execution.node;

import java.net.URI;
import java.time.Duration;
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
 * No field may keep the protected values or the step values. Only the start value and the URLs of a list can hold one,
 * when the node has such a placeholder there.
 */
final class OperationNodeRequest implements LastRequest<RequestEnd> {

	private final FilledOperationNode node;

	private final ConnectorParts connector;

	private final RequestClient client;

	private final EvaluationThreads evaluations;

	private PagedResponse pages;

	private Object pageValue;

	private NodeField cursorField;

	private URI pageUrl;

	private long remainingBodyBytes;

	private Integer lastStatusCode;

	OperationNodeRequest(FilledOperationNode node, ConnectorParts connector, RequestClient client,
			EvaluationThreads evaluations) {
		this.node = node;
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
		NodeErrors errors = new NodeErrors(node.alias(), node.path(), node.round(), cursorField);
		Optional<PreparedRequest> request = requestWith(stepValues, errors);
		if (request.isEmpty()) {
			return new Result<>(new RequestEnd.Ended(new IncorrectNode(errors.list())), Answer.NOT_SENT);
		}
		RequestLimits limits = new RequestLimits(timeLimit(), connector.limits().tlsCertificateCheck(), remainingBodyBytes);
		FullOutcome outcome = client.sendForFullResponse(request.get(), limits, connector.proxy().get());
		if (outcome.statusCode() != null) {
			lastStatusCode = outcome.statusCode();
		}
		return new Result<>(endOf(outcome, request.get().uri()), Answer.of(outcome.reason(), outcome.statusCode()));
	}

	/**
	 * Not for an authentication step: more than 1 node uses the values of a step, so each step has the time limit of the
	 * connector.
	 */
	private Duration timeLimit() {
		return node.timeLimit() == null ? connector.limits().timeout() : node.timeLimit();
	}

	Integer lastStatusCode() {
		return lastStatusCode;
	}

	/**
	 * Only this method has all protected values: while the request waits for its response, only the ones that it sends
	 * stay in the memory.
	 */
	private Optional<PreparedRequest> requestWith(StepItemValues stepValues, NodeErrors errors) {
		ItemValues values = new ItemValues(connector.shared(), connector.protectedValues().get(), stepValues.values());
		NodeFields fields = node.fields();
		NodeTexts texts = NodeTexts.ofASend(fields.placeholders(), values, errors);
		Optional<String> method = NodeRequestWriter.method(fields, errors);
		// The URL of a page needs no comparison here: a next URL with another address ends the list before.
		Optional<RequestNodeUrl> url = pageUrl == null ? NodeUrl.ofASend(fields, node.address(), values, errors)
				: Optional.of(RequestNodeUrl.ofAPage(pageUrl));
		return new NodeRequestWriter(fieldsOfThePage(texts, errors), texts, errors).request(method, url);
	}

	private NodeFields fieldsOfThePage(NodeTexts texts, NodeErrors errors) {
		NodeFields fields = node.fields();
		if (pageUrl != null) {
			return fields.withoutUrlParameters();
		}
		if (pages == null) {
			// Also for a repeat of the first page, because new authentication steps can give another start value.
			pageValue = fields.pagination().map(pagination -> pagination.startIn(fields, texts, errors)).orElse(null);
		}
		return pageValue == null ? fields
				: fields.pageTarget().orElseThrow().with(fields, RunValue.of(pageValue));
	}

	private RequestEnd endOf(FullOutcome outcome, URI url) {
		if (outcome.reason() != null) {
			return failed(outcome.reason(), List.of(), outcome.statusCode(), outcome.response());
		}
		if (node.connector().operation() == null) {
			return done(outcome.response());
		}
		return node.fields()
			.pagination()
			.map(pagination -> endOfPage(outcome.response(), outcome.bodyBytes(), url, pagination))
			.orElseGet(() -> endOf(outcome.response()));
	}

	private RequestEnd endOf(ReceivedResponse response) {
		return switch (evaluations.conditions(node.connector().operation().responses(), response, node.limits())) {
			case ConditionsResult.DoesNotApply _ -> done(response);
			case ConditionsResult.Applies applies -> failed(applies, response);
			case ConditionsResult.AboveLimit _ -> endedBy(response, NodeErrorCode.ABOVE_LIMIT,
					RequestMessages.ofUnreadableResponse(node.alias()));
		};
	}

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
			case PageResult.Last(ReceivedResponse all) -> done(all);
			case PageResult.ConditionApplies(ConditionsResult.Applies applies) -> failed(applies, page);
			case PageResult.AboveLimit _ ->
				endedBy(page, NodeErrorCode.ABOVE_LIMIT, RequestMessages.ofPageAboveALimit(alias));
			case PageResult.UnknownFormat _ ->
				endedBy(page, NodeErrorCode.UNKNOWN_FORMAT, RequestMessages.ofPageWithoutJson(alias));
			case PageResult.RepeatedPage _ ->
				endedBy(page, NodeErrorCode.REPEATED_PAGE, RequestMessages.ofARepeatedPage(alias));
			case PageResult.AnotherAddress _ ->
				endedBy(page, NodeErrorCode.NEXT_ADDRESS, RequestMessages.ofAnotherNextAddress(alias));
			// Without the status code and the response of the page: the request for the next page failed, and it did
			// not go out.
			case PageResult.TooLongValue _ ->
				ended(null, NodeErrorCode.INCORRECT_VALUE, RequestMessages.ofAnIncorrectNextValue(alias), null);
		};
	}

	private RequestEnd done(ReceivedResponse response) {
		return new RequestEnd.Ended(new NodeResult.Done(response, node.filledRequest()));
	}

	private RequestEnd endedBy(ReceivedResponse response, NodeErrorCode code, String message) {
		return ended(response.statusCode(), code, message, response);
	}

	private RequestEnd ended(Integer statusCode, NodeErrorCode code, String message, ReceivedResponse response) {
		return new RequestEnd.Ended(new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), null, statusCode,
				code, message, response, node.filledRequest()));
	}

	private RequestEnd failed(ConditionsResult.Applies conditions, ReceivedResponse response) {
		return failed(RequestOutcome.Reason.ERROR_CONDITION, conditions.paths(), response.statusCode(), response);
	}

	private RequestEnd failed(RequestOutcome.Reason reason, List<String> paths, Integer statusCode,
			ReceivedResponse response) {
		return ended(statusCode, NodeErrorCode.of(reason), messageOf(reason, paths, statusCode), response);
	}

	private String messageOf(RequestOutcome.Reason reason, List<String> paths, Integer statusCode) {
		int timeoutSeconds = (int) timeLimit().toSeconds();
		if (reason == RequestOutcome.Reason.TIMEOUT && node.timeLimit() != null) {
			return RequestMessages.ofTimeLimitOfANode(node.alias(), timeoutSeconds);
		}
		List<String> items = RequestFactsReader.itemsOf(node.itemNames(), connector.shared());
		return RequestMessages.ofOperationNode(node.alias(), reason, statusCode, items, paths, timeoutSeconds);
	}

}
