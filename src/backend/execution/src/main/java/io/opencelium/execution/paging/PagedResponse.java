package io.opencelium.execution.paging;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.StringJoiner;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.ConditionsResult;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.PagePaths;
import io.opencelium.execution.path.PageReading;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.ReceivedResponse;

/** Keeps the pages only as JSON texts, because their JSON values need many times that memory. */
public final class PagedResponse {

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String FALSE = "false";

	private final PageSequence sequence;

	private final List<Response> responses;

	private final PagePaths paths;

	private final PathLimits limits;

	private final EvaluationThreads evaluations;

	private long elements;

	private StringJoiner body;

	private Map<String, List<String>> contentType;

	public PagedResponse(Operation operation, long start, PathLimits limits, EvaluationThreads evaluations) {
		this(operation, numbersFrom(start, operation.pagination()), limits, evaluations);
	}

	private PagedResponse(Operation operation, PageSequence sequence, PathLimits limits,
			EvaluationThreads evaluations) {
		Pagination pagination = operation.pagination();
		this.sequence = sequence;
		this.responses = operation.responses();
		this.paths = new PagePaths(pathOf(pagination.items()), pathOf(pagination.total()), pathOf(pagination.more()),
				pathOf(pagination.next()));
		this.limits = limits;
		this.evaluations = evaluations;
		this.elements = sequence.elementsBeforeTheFirstPage();
	}

	public static PagedResponse ofCursor(Operation operation, Object start, PathLimits limits,
			EvaluationThreads evaluations) {
		return new PagedResponse(operation, new PageSequence.ByCursor(start), limits, evaluations);
	}

	public static PagedResponse ofLink(Operation operation, PathLimits limits, EvaluationThreads evaluations) {
		return new PagedResponse(operation, new PageSequence.ByUrl(), limits, evaluations);
	}

	private static PageSequence numbersFrom(long start, Pagination pagination) {
		return switch (PagingKind.of(pagination).orElse(null)) {
			case OFFSET -> new PageSequence.ByOffset(start);
			case PAGE -> new PageSequence.ByPageNumber(start);
			case CURSOR, LINK -> throw new IllegalArgumentException("The next value of the paging kind is no number.");
			case null -> throw new IllegalArgumentException("The pagination has no paging kind.");
		};
	}

	private static InvokerPath pathOf(String text) {
		return text == null ? null : InvokerPath.parse(text);
	}

	/**
	 * The caller must make {@code first}, the URL that the node gives for the first page, again for each request: it
	 * can hold a protected value. The result is empty when the next URL is too long.
	 */
	public Optional<URI> nextUrl(URI first) {
		return sequence.nextUrl(first);
	}

	public PageResult add(ReceivedResponse page, URI request) {
		return switch (evaluations.page(responses, paths, page, body == null, limits)) {
			case PageReading.Read read -> resultOf(page, read, request);
			case PageReading.ConditionApplies(ConditionsResult.Applies conditions) ->
				new PageResult.ConditionApplies(conditions);
			case PageReading.AboveLimit _ -> new PageResult.AboveLimit();
			case PageReading.NoJson _ -> new PageResult.UnknownFormat();
		};
	}

	private PageResult resultOf(ReceivedResponse page, PageReading.Read read, URI request) {
		if (body == null) {
			if (read.count() == 0) {
				return new PageResult.Last(page);
			}
			body = new StringJoiner(",", read.around().before() + "[", "]" + read.around().after());
			contentType = contentTypeOf(page);
		}
		if (read.count() > 0) {
			body.add(read.elements());
		}
		elements += read.count();
		// The next value of the last page has no effect, so an incorrect one is no error.
		Optional<PageResult> next = isLast(read) ? Optional.empty() : sequence.after(read, request);
		return next.orElseGet(() -> new PageResult.Last(joinedResponse(page)));
	}

	private boolean isLast(PageReading.Read read) {
		if (read.count() == 0 || Boolean.FALSE.equals(read.more()) || FALSE.equals(read.more())) {
			return true;
		}
		// Another value, for example -1 for an unknown number, ends no list, because the list could lose elements.
		OptionalLong total = WholeNumber.of(read.total());
		return total.isPresent() && total.getAsLong() <= elements;
	}

	/** The body comes from the first page, so the header with its format does too. */
	private ReceivedResponse joinedResponse(ReceivedResponse last) {
		Map<String, List<String>> headers = new LinkedHashMap<>(last.headers());
		headers.keySet().removeIf(CONTENT_TYPE::equalsIgnoreCase);
		headers.putAll(contentType);
		return new ReceivedResponse(last.statusCode(), headers, body.toString());
	}

	private static Map<String, List<String>> contentTypeOf(ReceivedResponse page) {
		Map<String, List<String>> found = new LinkedHashMap<>(page.headers());
		found.keySet().removeIf(name -> !CONTENT_TYPE.equalsIgnoreCase(name));
		return found;
	}

}
