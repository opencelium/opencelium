package io.opencelium.execution.paging;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.paging.PageResult.Last;
import io.opencelium.execution.paging.PageResult.Next;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.RequestedPages;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The next value and the last page of a list with the paging kind {@code offset} or {@code page}. The next offset is
 * the offset of the page and the number of its array elements together, also for a page that is smaller than the pages
 * before it. The next page number is the page number and 1.
 * <p>
 * A page is the last one when its page array is empty, when {@code more} gives {@code false}, or when the list has all
 * elements of {@code total}. For {@code offset}, the next value tells that. For {@code page}, the number of the array
 * elements of all pages tells it. A {@code total} that is no whole number of 0 or more ends no list, for example -1 for
 * an unknown number. A text gives a {@code total} only when it has digits and no other character. A {@code more} that
 * gives no {@code false} ends no list too.
 */
@Timeout(30)
class PageNumberTest {

	private static final Pagination BY_OFFSET = pagination("offset", "body.$.total", "body.$.more");

	private static final Pagination BY_PAGE = pagination("page", "body.$.total", "body.$.more");

	private static final Pagination IN_HEADERS = pagination("offset", "header.$.x-total-count", "header.$.x-more");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void addGivesTheOffsetAndTheNumberOfTheElementsTogetherWhenThePagingKindIsOffset() {
		RequestedPages pages = pagesOf(BY_OFFSET, 10);

		assertEquals(new Next(12), pages.add(json("{ \"items\": [ 1, 2 ] }")));
		assertEquals(new Next(13), pages.add(json("{ \"items\": [ 3 ] }")));
		assertEquals(new Next(16), pages.add(json("{ \"items\": [ 4, null, [ 5, 6 ] ] }")));
	}

	@Test
	void addGivesThePageNumberAnd1TogetherWhenThePagingKindIsPage() {
		RequestedPages pages = pagesOf(BY_PAGE, 0);

		assertEquals(new Next(1), pages.add(json("{ \"items\": [ 1, 2 ] }")));
		assertEquals(new Next(2), pages.add(json("{ \"items\": [ 3 ] }")));
		assertEquals(new Next(3), pages.add(json("{ \"items\": [ 4, 5 ] }")));
	}

	/** A start value has 15 digits or less, and the next value can have more. */
	@Test
	void addGivesTheNextValueWith16DigitsWhenTheStartValueIsTheHighestOne() {
		ReceivedResponse page = json("{ \"items\": [ 1, 2 ] }");

		assertEquals(new Next(1_000_000_000_000_001L), pagesOf(BY_OFFSET, 999_999_999_999_999L).add(page));
		assertEquals(new Next(1_000_000_000_000_000L), pagesOf(BY_PAGE, 999_999_999_999_999L).add(page));
	}

	/** An XML list of 1 element has this form in JSON. */
	@Test
	void addCounts1ElementWhenThePageArrayIsAValueThatIsNoArray() {
		RequestedPages pages = pagesOf(BY_OFFSET, 0);

		assertEquals(new Next(1), pages.add(json("{ \"items\": { \"id\": 1, \"tags\": [ 7, 8 ] } }")));
		assertEquals(new Next(2), pages.add(json("{ \"items\": \"Router 7\" }")));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("lastPages")
	void addGivesTheLastPageWhen1ConditionIsTrue(String kind, String description, Pagination pagination, long start,
			ReceivedResponse page) {
		assertInstanceOf(Last.class, pagesOf(pagination, start).add(page));
	}

	/** Each argument: the paging kind, a description, the pagination, the start value and the first page. */
	static Stream<Arguments> lastPages() {
		return Stream
			.of(ofEachKind("an empty page array", json("{ \"items\": [], \"total\": 5 }")),
				ofEachKind("an empty page array, and more is true", json("{ \"items\": [], \"more\": true }")),
				ofEachKind("no page array", json("{ \"id\": 7 }")),
				ofEachKind("null as the page array", json("{ \"items\": null }")),
				ofEachKind("more is false", json("{ \"items\": [ 1, 2 ], \"more\": false, \"total\": 5 }")),
				ofEachKind("more is the text false", json("{ \"items\": [ 1, 2 ], \"more\": \"false\" }")),
				ofEachKind("total is the number of the elements", json("{ \"items\": [ 1, 2 ], \"total\": 2 }")),
				ofEachKind("total is reached, and more is true",
						json("{ \"items\": [ 1, 2 ], \"total\": 2, \"more\": true }")),
				ofEachKind("total is smaller than the number of the elements",
						json("{ \"items\": [ 1, 2 ], \"total\": 1 }")),
				ofEachKind("total is a number with a point", json("{ \"items\": [ 1, 2 ], \"total\": 2.0 }")),
				ofEachKind("total is a text", json("{ \"items\": [ 1, 2 ], \"total\": \"2\" }")),
				ofEachKind("no body and no media type", ResponseFixture.withoutBody()),
				ofEachKind("an empty body with the media type of JSON", json("")),
				ofEachKind("an empty body with the media type of XML", ResponseFixture.ofType("application/xml", "")))
			.flatMap(Function.identity());
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("pagesBeforeTheLastOne")
	void addGivesTheNextValueWhenNoConditionIsTrue(String kind, String description, Pagination pagination, long start,
			ReceivedResponse page) {
		assertEquals(new Next(2), pagesOf(pagination, start).add(page));
	}

	/**
	 * Each argument: the paging kind, a description, the pagination, the start value and the first page. The number
	 * 18446744073709551616 is above each {@code long}, and its last 64 bits are 0. The full text of
	 * {@code 1E+999999999} needs 1 GB.
	 */
	static Stream<Arguments> pagesBeforeTheLastOne() {
		return Stream
			.of(ofEachKind("no total and no more", json("{ \"items\": [ 1, 2 ] }")),
				ofEachKind("null as total and as more",
						json("{ \"items\": [ 1, 2 ], \"total\": null, \"more\": null }")),
				ofEachKind("total is larger", json("{ \"items\": [ 1, 2 ], \"total\": 3 }")),
				ofEachKind("total is a larger text", json("{ \"items\": [ 1, 2 ], \"total\": \"3\" }")),
				ofEachKind("total is a text that is no number", json("{ \"items\": [ 1, 2 ], \"total\": \"many\" }")),
				ofEachKind("total is an empty text", json("{ \"items\": [ 1, 2 ], \"total\": \"\" }")),
				ofEachKind("total is -1", json("{ \"items\": [ 1, 2 ], \"total\": -1 }")),
				ofEachKind("total is the text -1", json("{ \"items\": [ 1, 2 ], \"total\": \"-1\" }")),
				ofEachKind("total is a text with a point", json("{ \"items\": [ 1, 2 ], \"total\": \"2.0\" }")),
				ofEachKind("total is a text with a sign", json("{ \"items\": [ 1, 2 ], \"total\": \"+2\" }")),
				ofEachKind("total is a fraction", json("{ \"items\": [ 1, 2 ], \"total\": 1.5 }")),
				ofEachKind("total is true", json("{ \"items\": [ 1, 2 ], \"total\": true }")),
				ofEachKind("total is an object", json("{ \"items\": [ 1, 2 ], \"total\": { \"value\": 2 } }")),
				ofEachKind("total is above each long",
						json("{ \"items\": [ 1, 2 ], \"total\": 18446744073709551616 }")),
				ofEachKind("total is a text above each long",
						json("{ \"items\": [ 1, 2 ], \"total\": \"18446744073709551616\" }")),
				ofEachKind("total has a very large exponent", json("{ \"items\": [ 1, 2 ], \"total\": 1E+999999999 }")),
				ofEachKind("more is true", json("{ \"items\": [ 1, 2 ], \"more\": true }")),
				ofEachKind("more is the text true", json("{ \"items\": [ 1, 2 ], \"more\": \"true\" }")))
			.flatMap(Function.identity());
	}

	/** The start value is 0 for {@code offset} and 1 for {@code page}, so 2 elements give the next value 2 for both. */
	private static Stream<Arguments> ofEachKind(String description, ReceivedResponse page) {
		return Stream.of(arguments("offset", description, BY_OFFSET, 0L, page),
				arguments("page", description, BY_PAGE, 1L, page));
	}

	/** The list starts at the offset 10, so its next offset is 12. */
	@Test
	void addComparesTotalWithTheNextOffsetWhenThePagingKindIsOffset() {
		assertInstanceOf(Last.class, pagesOf(BY_OFFSET, 10).add(json("{ \"items\": [ 1, 2 ], \"total\": 12 }")));
		assertEquals(new Next(12), pagesOf(BY_OFFSET, 10).add(json("{ \"items\": [ 1, 2 ], \"total\": 13 }")));
	}

	/** The next page number 6 is larger than {@code total}, and the next page number 3 is smaller. */
	@Test
	void addComparesTotalWithTheElementsOfAllPagesWhenThePagingKindIsPage() {
		String page = "{ \"items\": [ 1, 2 ], \"total\": 4 }";

		RequestedPages fromPage5 = pagesOf(BY_PAGE, 5);
		assertEquals(new Next(6), fromPage5.add(json(page)));
		assertInstanceOf(Last.class, fromPage5.add(json(page)));

		RequestedPages fromPage1 = pagesOf(BY_PAGE, 1);
		assertEquals(new Next(2), fromPage1.add(json(page)));
		assertInstanceOf(Last.class, fromPage1.add(json(page)));
	}

	/** The list can become smaller or larger while the engine reads it. */
	@Test
	void addUsesTheTotalOfTheLastResponseWhenThePagesGiveDifferentTotals() {
		RequestedPages pages = pagesOf(BY_OFFSET, 0);

		assertEquals(new Next(2), pages.add(json("{ \"items\": [ 1, 2 ], \"total\": 4 }")));
		assertEquals(new Next(4), pages.add(json("{ \"items\": [ 3, 4 ], \"total\": 6 }")));
		assertInstanceOf(Last.class, pages.add(json("{ \"items\": [ 5 ], \"total\": 5 }")));
	}

	/** A header value is always a text, and the case of a header name is not important. */
	@ParameterizedTest(name = "total is {0}, and more is {1}")
	@CsvSource({ "2, true", "3, false" })
	void addGivesTheLastPageWhenAHeaderEndsTheList(String total, String more) {
		assertInstanceOf(Last.class, pagesOf(IN_HEADERS, 0).add(pageWithHeaders(total, more)));
	}

	/** The body has another {@code total}, which would end the list. */
	@Test
	void addGivesTheNextValueWhenNoHeaderEndsTheList() {
		assertEquals(new Next(2), pagesOf(IN_HEADERS, 0).add(pageWithHeaders("3", "true")));
	}

	/** @return a page with 2 array elements, and with 2 as the {@code total} in its body */
	private static ReceivedResponse pageWithHeaders(String total, String more) {
		return new ReceivedResponse(200, Map.of("Content-Type", List.of("application/json"), "X-Total-Count",
				List.of(total), "X-More", List.of(more)), "{ \"items\": [ 1, 2 ], \"total\": 2 }");
	}

	private static RequestedPages pagesOf(Pagination pagination, long start) {
		return new RequestedPages(new PagedResponse(
				new Operation("getItems", null, null, new Request("GET", "{url}/items", List.of(), List.of(), null),
						pagination, List.of(response("200"))),
				start, RunFixture.DEFAULT_LIMITS, EVALUATION_THREADS));
	}

	private static Pagination pagination(String kind, String total, String more) {
		return new Pagination(kind, "start", null, null, null, "body.$.items", total, more);
	}

}
