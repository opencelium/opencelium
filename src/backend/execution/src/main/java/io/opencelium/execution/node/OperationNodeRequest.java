package io.opencelium.execution.node;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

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
 * The object stays in the memory during each wait, so no field may keep a protected value, a step value or a URL with
 * one. Only the numbers of the pages can come from such a value: they continue from the start value of the list.
 */
final class OperationNodeRequest implements LastRequest<RequestEnd> {

	private final FilledOperationNode node;

	private final ConnectorParts connector;

	private final RequestClient client;

	private final EvaluationThreads evaluations;

	private final OpenRequest open;

	private PagedResponse pages;

	private @Nullable Object pageValue;

	private @Nullable NodeField nextValueField;

	private long remainingBodyBytes;

	private Integer lastStatusCode;

	OperationNodeRequest(FilledOperationNode node, ConnectorParts connector, RequestClient client,
			EvaluationThreads evaluations, OpenRequest open) {
		this.node = node;
		this.connector = connector;
		this.client = client;
		this.evaluations = evaluations;
		this.open = open;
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
		NodeErrors errors = new NodeErrors(node.alias(), node.path(), node.round(), nextValueField);
		Optional<PageRequest> page = requestWith(stepValues, errors);
		if (page.isEmpty()) {
			return new Result<>(new RequestEnd.Ended(new IncorrectNode(errors.list())), Answer.NOT_SENT);
		}
		RequestLimits limits = new RequestLimits(timeLimit(), connector.limits().tlsCertificateCheck(), remainingBodyBytes);
		if (!open.goesOut(page.get().request())) {
			return new Result<>(new RequestEnd.Ended(new NodeResult.Stopped(lastStatusCode)), Answer.NOT_SENT);
		}
		FullOutcome outcome = client.sendForFullResponse(page.get().request(), limits, connector.proxy().get(),
				connector.shared().refusalRules());
		if (outcome.statusCode() != null) {
			lastStatusCode = outcome.statusCode();
		}
		return new Result<>(endOf(outcome, page.get()), Answer.of(outcome.reason(), outcome.statusCode()),
				outcome.refusal());
	}

	@Override
	public void beforeTheRepeatAfterUnauthorized() {
		open.hasItsFailure();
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
	private Optional<PageRequest> requestWith(StepItemValues stepValues, NodeErrors errors) {
		ItemValues values = new ItemValues(connector.shared(), connector.protectedValues().get(), stepValues.values());
		NodeFields fields = node.fields();
		NodeTexts texts = NodeTexts.ofASend(fields.placeholders(), values, errors);
		Optional<String> method = NodeRequestWriter.method(fields, errors);
		Optional<RequestNodeUrl> url = NodeUrl.ofASend(fields, node.address(), values, errors);
		Object value = pages != null ? pageValue
				: fields.pagination().map(pagination -> pagination.startIn(fields, texts, errors)).orElse(null);
		NodeFields ofThePage = value == null ? fields
				: fields.pageTarget().orElseThrow().with(fields, RunValue.of(value));
		return new NodeRequestWriter(ofThePage, texts, errors).request(method, url)
			.flatMap(request -> toTheUrlOfThePage(request, errors))
			.map(request -> new PageRequest(request, value));
	}

	/** No query parameter of the node goes to a next URL, because each next URL replaces the query. */
	private Optional<PreparedRequest> toTheUrlOfThePage(PreparedRequest ofTheNode, NodeErrors errors) {
		if (pages == null) {
			return Optional.of(ofTheNode);
		}
		Optional<URI> url = pages.nextUrl(ofTheNode.uri());
		if (url.isEmpty()) {
			errors.tooLongUrl();
		}
		return url.map(next -> new PreparedRequest(ofTheNode.method(), next, ofTheNode.headers(), ofTheNode.body()));
	}

	private RequestEnd endOf(FullOutcome outcome, PageRequest sent) {
		if (outcome.reason() != null) {
			boolean refused = outcome.refusal() != null;
			NodeResult failed = refused
					? failed(outcome.statusCode(), NodeErrorCode.of(outcome.reason()),
							RequestMessages.ofARefusedOperationNode(node.alias(), outcome.statusCode()), outcome.response())
					: failed(outcome.reason(), List.of(), outcome.statusCode(), outcome.response());
			return new RequestEnd.Ended(failed, outcome.retryAfter(), refused);
		}
		if (node.connector().operation() == null) {
			return done(outcome.response());
		}
		return node.fields()
			.pagination()
			.map(pagination -> endOfPage(outcome.response(), outcome.bodyBytes(), sent, pagination))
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

	private RequestEnd endOfPage(ReceivedResponse page, long bodyBytes, PageRequest sent, NodePagination pagination) {
		remainingBodyBytes -= bodyBytes;
		if (pages == null) {
			pages = pagination.list(node, sent.value(), evaluations);
		}
		String alias = node.alias();
		return switch (pages.add(page, sent.request().uri())) {
			case PageResult.Next(long number) -> {
				pageValue = new PageNumber(number, sent.value() instanceof String).json();
				yield new RequestEnd.NextPage(page);
			}
			case PageResult.NextCursor(Object cursor) -> {
				pageValue = cursor;
				nextValueField = pagination.target().map(target -> target.fieldIn(node.fields())).orElseThrow();
				yield new RequestEnd.NextPage(page);
			}
			case PageResult.NextUrl _ -> {
				nextValueField = NodeField.URL;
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
		return new RequestEnd.Ended(failed(statusCode, code, message, response));
	}

	private RequestEnd failed(ConditionsResult.Applies conditions, ReceivedResponse response) {
		return new RequestEnd.Ended(
				failed(RequestOutcome.Reason.ERROR_CONDITION, conditions.paths(), response.statusCode(), response));
	}

	private NodeResult failed(RequestOutcome.Reason reason, List<String> paths, Integer statusCode,
			ReceivedResponse response) {
		return failed(statusCode, NodeErrorCode.of(reason), messageOf(reason, paths, statusCode), response);
	}

	private NodeResult failed(Integer statusCode, NodeErrorCode code, String message, ReceivedResponse response) {
		return new NodeResult.FailedRequest(node.alias(), node.round(), node.path(), null, statusCode, code, message,
				response, node.filledRequest());
	}

	private String messageOf(RequestOutcome.Reason reason, List<String> paths, Integer statusCode) {
		int timeoutSeconds = (int) timeLimit().toSeconds();
		if (reason == RequestOutcome.Reason.TIMEOUT && node.timeLimit() != null) {
			return RequestMessages.ofTimeLimitOfANode(node.alias(), timeoutSeconds);
		}
		List<String> items = RequestFactsReader.itemsOf(node.itemNames(), connector.shared());
		return RequestMessages.ofOperationNode(node.alias(), reason, statusCode, items, paths, timeoutSeconds);
	}

	/** Only for 1 send: a protected item can give the start value and a part of the request. */
	private record PageRequest(PreparedRequest request, @Nullable Object value) {

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "PageRequest[]";
		}

	}

}
