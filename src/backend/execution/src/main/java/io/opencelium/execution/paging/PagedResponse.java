package io.opencelium.execution.paging;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/**
 * Makes 1 response from the pages of a list, for 1 execution of an operation with a pagination. It reads each page, and
 * it tells the value for the request of the next page. It sends nothing.
 * <p>
 * The object keeps no page and no JSON value: it keeps the JSON text of the body of the first page without its page array,
 * and the JSON text of the array elements of each page. The last page joins these texts 1 time.
 */
public final class PagedResponse {

	/** The paging kind whose target is the number of the array elements before the page. */
	private static final String OFFSET = "offset";

	/** The paging kind whose target is the number of the page. */
	private static final String PAGE = "page";

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String FALSE = "false";

	private final boolean countsElements;

	private final List<Response> responses;

	private final PagePaths paths;

	private final PathLimits limits;

	private final EvaluationThreads evaluations;

	/** The value of the target in the request of the next page. */
	private long number;

	/** The number of the array elements of all pages until now. */
	private long elements;

	/** The body with the array elements of all pages until now; {@code null} before the first page. */
	private StringJoiner body;

	/** The header {@code Content-Type} of the first page, by its name; empty when the page has none. */
	private Map<String, List<String>> contentType;

	/**
	 * @param operation   the operation of the invoker, with a pagination of the paging kind {@code offset} or
	 *                    {@code page}, and with the error conditions of its responses
	 * @param start       the value of the target in the request of the first page
	 * @param limits      the limits of the run
	 * @param evaluations evaluate the paths of the operation in each page
	 * @throws IllegalArgumentException when {@link #isPossibleFor} gives {@code false}, and when a path of the pagination is
	 *                                  not correct, which the check of an invoker refuses; the message holds no path
	 */
	public PagedResponse(Operation operation, long start, PathLimits limits, EvaluationThreads evaluations) {
		Pagination pagination = operation.pagination();
		if (!isPossibleFor(pagination)) {
			throw new IllegalArgumentException("The paging kind counts no pages.");
		}
		this.countsElements = OFFSET.equals(pagination.kind());
		this.responses = operation.responses();
		this.paths = new PagePaths(pathOf(pagination.items()), pathOf(pagination.total()), pathOf(pagination.more()));
		this.limits = limits;
		this.evaluations = evaluations;
		this.number = start;
	}

	/**
	 * Makes the object for the paging kind {@code cursor}.
	 *
	 * @param operation   the operation of the invoker, with a pagination of the paging kind {@code cursor}, and with the
	 *                    error conditions of its responses
	 * @param start       the JSON value of the target in the request of the first page; {@code null} when this request has
	 *                    no value there
	 * @param limits      the limits of the run
	 * @param evaluations evaluate the paths of the operation in each page
	 */
	public static PagedResponse ofCursor(Operation operation, Object start, PathLimits limits,
			EvaluationThreads evaluations) {
		throw new UnsupportedOperationException("The paging kind cursor has no implementation.");
	}

	/**
	 * Makes the object for the paging kind {@code link}.
	 *
	 * @param operation   the operation of the invoker, with a pagination of the paging kind {@code link}, and with the
	 *                    error conditions of its responses
	 * @param first       the URL of the request of the first page, with its query
	 * @param limits      the limits of the run
	 * @param evaluations evaluate the paths of the operation in each page
	 */
	public static PagedResponse ofLink(Operation operation, URI first, PathLimits limits,
			EvaluationThreads evaluations) {
		throw new UnsupportedOperationException("The paging kind link has no implementation.");
	}

	/** @return {@code true} for a paging kind whose next value is a number that this class can calculate */
	public static boolean isPossibleFor(Pagination pagination) {
		return OFFSET.equals(pagination.kind()) || PAGE.equals(pagination.kind());
	}

	private static InvokerPath pathOf(String text) {
		return text == null ? null : InvokerPath.parse(text);
	}

	/**
	 * @param page the full response of the next page, with a status code {@code 2XX}; the caller gives the pages in
	 *             their order
	 * @return what the page gives; after another result than {@link PageResult.Next}, the caller gives no page
	 */
	public PageResult add(ReceivedResponse page) {
		return switch (evaluations.page(responses, paths, page, body == null, limits)) {
			case PageReading.Read read -> resultOf(page, read);
			case PageReading.ConditionApplies(ConditionsResult.Applies conditions) ->
				new PageResult.ConditionApplies(conditions);
			case PageReading.AboveLimit _ -> new PageResult.AboveLimit();
			case PageReading.NoJson _ -> new PageResult.UnknownFormat();
		};
	}

	private PageResult resultOf(ReceivedResponse page, PageReading.Read read) {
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
		number += countsElements ? read.count() : 1;
		return isLast(read) ? new PageResult.Last(joinedResponse(page)) : new PageResult.Next(number);
	}

	private boolean isLast(PageReading.Read read) {
		if (read.count() == 0 || Boolean.FALSE.equals(read.more()) || FALSE.equals(read.more())) {
			return true;
		}
		// Another value, for example -1 for an unknown number, ends no list, because the list could lose elements.
		OptionalLong total = WholeNumber.of(read.total());
		return total.isPresent() && total.getAsLong() <= (countsElements ? number : elements);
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
