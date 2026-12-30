package io.opencelium.execution.paging;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.path.ConditionsResult;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.RequestedPages;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.ofType;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The 1 response of a list in pages: the body of the first page, with the array elements of all pages at the place of
 * the page array, and the status code and the headers of the last page. Only the header {@code Content-Type} is the one
 * of the first page, because it tells the format of the body. Each array element keeps its value and its place in the
 * order of the pages. A list without an array element gives the body of its page without a change.
 * <p>
 * A page that the engine cannot use gives no response: an error condition of the operation applies to it, its body is a
 * text, or its body is above a limit of the run.
 * <p>
 * The header {@code X-More} of a page tells if the page is the last one.
 */
@Timeout(60)
class PagedResponseTest {

	private static final String JSON = "application/json";

	private static final String ITEMS = "body.$.items";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("lists")
	void addGivesTheBodyOfTheFirstPageWithTheElementsOfAllPagesWhenThePageIsTheLastOne(String description,
			String items, List<String> bodies, String expected) {
		RequestedPages pages = pagesOf(items);
		for (String body : bodies.subList(0, bodies.size() - 1)) {
			assertInstanceOf(PageResult.Next.class, pages.add(page(body, "true")));
		}

		PageResult.Last last = assertInstanceOf(PageResult.Last.class, pages.add(page(bodies.getLast(), "false")));

		assertEquals(valueOf(expected), valueOf(last.response().body()));
	}

	/** Each argument: a description, the path of the page array, the body of each page, and the 1 body of all pages. */
	static Stream<Arguments> lists() {
		return Stream.of(
				arguments("the other members are the ones of the first page", ITEMS,
						List.of("{ \"total\": 5, \"items\": [ { \"id\": 1 }, { \"id\": 2 } ], \"page\": 1 }",
								"{ \"total\": 6, \"items\": [ { \"id\": 3 }, { \"id\": 4 } ], \"new\": true }",
								"{ \"items\": [ { \"id\": 5 } ] }"),
						"""
								{ "total": 5, "page": 1,
								  "items": [ { "id": 1 }, { "id": 2 }, { "id": 3 }, { "id": 4 }, { "id": 5 } ] }"""),
				arguments("the full body is the page array", "body.$", List.of("[ 1, 2 ]", "[3]", " [ 4 ] "),
						"[ 1, 2, 3, 4 ]"),
				arguments("the page array is in other objects", "body.$.data.list.items",
						List.of("{ \"data\": { \"list\": { \"items\": [ 1 ], \"id\": 7 } }, \"items\": [ 9 ] }",
								"{ \"data\": { \"list\": { \"items\": [ 2 ] } } }"),
						"{ \"data\": { \"list\": { \"items\": [ 1, 2 ], \"id\": 7 } }, \"items\": [ 9 ] }"),
				arguments("the path has an index and a name in quotes", "body.$.results[1]['my.items']",
						List.of("{ \"results\": [ { \"my.items\": [ 8 ] }, { \"my.items\": [ 1 ] } ] }",
								"{ \"results\": [ { \"my.items\": [ 9 ] }, { \"my.items\": [ 2 ] } ] }"),
						"{ \"results\": [ { \"my.items\": [ 8 ] }, { \"my.items\": [ 1, 2 ] } ] }"),
				arguments("a negative index names the last element of each page", "body.$.results[-1].items",
						List.of("{ \"results\": [ { \"items\": [ 8 ] }, { \"items\": [ 1 ] } ] }",
								"{ \"results\": [ { \"items\": [ 2 ] } ] }",
								"{ \"results\": [ { \"items\": [ 9 ] }, { \"items\": [ 9 ] }, { \"items\": [ 3 ] } ] }"),
						"{ \"results\": [ { \"items\": [ 8 ] }, { \"items\": [ 1, 2, 3 ] } ] }"),
				arguments("the page array is an element of the full body", "body.$[-1]",
						List.of("[ { \"total\": 3 }, [ 1, 2 ] ]", "[ { \"total\": 3 }, [ 3 ] ]"),
						"[ { \"total\": 3 }, [ 1, 2, 3 ] ]"),
				arguments("the names have characters of other path forms", "body.$['a/b']['m~n']['p:q,r']['0']",
						List.of("{ \"a/b\": { \"m~n\": { \"p:q,r\": { \"0\": [ 1 ] } } } }",
								"{ \"a/b\": { \"m~n\": { \"p:q,r\": { \"0\": [ 2 ] } } } }"),
						"{ \"a/b\": { \"m~n\": { \"p:q,r\": { \"0\": [ 1, 2 ] } } } }"),
				arguments("another object before it has a member with the same name", ITEMS,
						List.of("{ \"meta\": { \"items\": [ 9 ] }, \"note\": \"items\", \"items\": [ 1 ] }",
								"{ \"items\": [ 2 ] }"),
						"{ \"meta\": { \"items\": [ 9 ] }, \"note\": \"items\", \"items\": [ 1, 2 ] }"),
				arguments("the last member with the name of the page array counts", ITEMS,
						List.of("{ \"items\": [ 9 ], \"items\": [ 1 ] }", "{ \"items\": [ 9 ], \"items\": [ 2 ] }"),
						"{ \"items\": [ 1, 2 ] }"),
				arguments("a value that is no array is 1 element", ITEMS,
						List.of("{ \"items\": { \"id\": 1 } }", "{ \"items\": [ { \"id\": 2 } ] }",
								"{ \"items\": { \"id\": 3 } }"),
						"{ \"items\": [ { \"id\": 1 }, { \"id\": 2 }, { \"id\": 3 } ] }"),
				arguments("1 page with a value that is no array", ITEMS, List.of("{ \"items\": { \"id\": 1 } }"),
						"{ \"items\": [ { \"id\": 1 } ] }"),
				arguments("1 page", ITEMS, List.of("{ \"items\": [ 1, 2 ], \"total\": 2 }"),
						"{ \"items\": [ 1, 2 ], \"total\": 2 }"),
				arguments("1 page with an empty page array", ITEMS, List.of("{ \"items\": [], \"total\": 0 }"),
						"{ \"items\": [], \"total\": 0 }"),
				arguments("an empty last page", ITEMS, List.of("{ \"items\": [ 1 ] }", "{ \"items\": [] }"),
						"{ \"items\": [ 1 ] }"),
				arguments("a last page without a page array", ITEMS, List.of("{ \"items\": [ 1 ] }", "{ \"id\": 7 }"),
						"{ \"items\": [ 1 ] }"),
				arguments("an element that is an array stays 1 element", ITEMS,
						List.of("{ \"items\": [ [ 1, 2 ], [] ] }", "{ \"items\": [ [ 3 ] ] }"),
						"{ \"items\": [ [ 1, 2 ], [], [ 3 ] ] }"),
				arguments("a number keeps its digits, and a text its characters", ITEMS,
						List.of("{ \"items\": [ 12345678901234567890, 1.10, null, \"a]\\\"b,\\u20ac\" ] }",
								"{ \"items\": [ { \"text\": \"}],[\\\\\" }, 0.10, true ] }"),
						"""
								{ "items": [ 12345678901234567890, 1.10, null, "a]\\"b,\\u20ac", { "text": "}],[\\\\" },
								             0.10, true ] }"""));
	}

	/** The external system can give the status code 206 until the last page. */
	@Test
	void addGivesTheStatusCodeAndTheHeadersOfTheLastPageWhenThePagesHaveDifferentOnes() {
		RequestedPages pages = pagesOf(ITEMS);
		pages.add(new ReceivedResponse(206, Map.of("Content-Type", List.of(JSON), "X-More", List.of("true"),
				"X-Request-Id", List.of("r-1"), "X-First", List.of("1")), "{ \"items\": [ 1 ] }"));

		PageResult.Last last = assertInstanceOf(PageResult.Last.class,
				pages.add(new ReceivedResponse(200, Map.of("Content-Type", List.of(JSON), "X-More", List.of("false"),
						"X-Request-Id", List.of("r-2"), "X-Tag", List.of("a", "b")), "{ \"items\": [ 2 ] }")));

		assertAll(() -> assertEquals(200, last.response().statusCode()),
				() -> assertEquals(Map.of("Content-Type", List.of(JSON), "X-More", List.of("false"), "X-Request-Id",
						List.of("r-2"), "X-Tag", List.of("a", "b")), last.response().headers()));
	}

	/** The status code 204 has no body, so it ends the list. */
	@Test
	void addGivesTheElementsOfTheEarlierPagesWhenTheLastPageHasNoBody() {
		RequestedPages pages = pagesOf(ITEMS);
		pages.add(page("{ \"items\": [ 1, 2 ], \"id\": 7 }", "true"));

		PageResult.Last last = assertInstanceOf(PageResult.Last.class, pages.add(ResponseFixture.withoutBody()));

		assertAll(() -> assertEquals(204, last.response().statusCode()),
				() -> assertEquals(valueOf("{ \"items\": [ 1, 2 ], \"id\": 7 }"), valueOf(last.response().body())));
	}

	/** The body comes from the first page. A last page without a body often has no media type. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("lastPagesWithAnotherMediaType")
	void addGivesTheContentTypeOfTheFirstPageWhenTheLastPageHasNoneOrAnotherOne(String description,
			ReceivedResponse lastPage) {
		RequestedPages pages = pagesOf(ITEMS);
		pages.add(new ReceivedResponse(200,
				Map.of("Content-Type", List.of("application/json; charset=utf-8"), "X-More", List.of("true")),
				"{ \"items\": [ 1 ] }"));

		PageResult.Last last = assertInstanceOf(PageResult.Last.class, pages.add(lastPage));

		assertAll(() -> assertEquals(List.of("application/json; charset=utf-8"), contentTypesOf(last.response())),
				() -> assertEquals(lastPage.statusCode(), last.response().statusCode()));
	}

	/** Each argument: a description and the last page. A header name is not case-sensitive. */
	static Stream<Arguments> lastPagesWithAnotherMediaType() {
		return Stream.of(arguments("the status code 204 without a media type", ResponseFixture.withoutBody()),
				arguments("no body, and the media type of a text",
						new ReceivedResponse(204, Map.of("Content-Type", List.of("text/plain")), "")),
				arguments("another JSON media type", new ReceivedResponse(200,
						Map.of("Content-Type", List.of("application/vnd.items+json"), "X-More", List.of("false")),
						"{ \"items\": [ 2 ] }")),
				arguments("a header name with another case", new ReceivedResponse(200,
						Map.of("content-type", List.of("application/vnd.items+json"), "x-more", List.of("false")),
						"{ \"items\": [ 2 ] }")));
	}

	/** The engine adds no page array, and it removes no {@code null}. Also the white space stays. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("listsWithoutAnElement")
	void addGivesTheResponseOfThePageWithoutAChangeWhenTheListHasNoArrayElement(String description, String items,
			ReceivedResponse page) {
		assertEquals(new PageResult.Last(page), pagesOf(items).add(page));
	}

	/** Each argument: a description, the path of the page array and the only page. */
	static Stream<Arguments> listsWithoutAnElement() {
		return Stream.of(arguments("no page array", ITEMS, page("{ \"id\": 7,  \"total\": 0 }", "true")),
				arguments("null as the page array", ITEMS, page("{ \"items\": null,  \"total\": 0 }", "true")),
				arguments("an empty page array", ITEMS, page("{ \"items\": [ ],  \"total\": 0 }", "true")),
				arguments("an empty page array that is the full body", "body.$", page(" [ ] ", "true")),
				arguments("the status code 204", ITEMS, ResponseFixture.withoutBody()),
				arguments("an empty body with the media type of JSON", ITEMS, page("", "true")));
	}

	/** The number of pages is the default limit of a run. Each page has 10 elements. */
	@Test
	void addGivesAllElementsInTheirOrderWhenTheListHas10000Pages() {
		RequestedPages pages = pagesOf(ITEMS);
		for (int i = 0; i < 9_999; i++) {
			assertInstanceOf(PageResult.Next.class, pages.add(page(bodyOf10From(i * 10), "true")));
		}

		PageResult.Last last = assertInstanceOf(PageResult.Last.class,
				pages.add(page(bodyOf10From(99_990), "false")));

		assertEquals(Map.of("items", IntStream.range(0, 100_000).boxed().toList()), valueOf(last.response().body()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pagesWithoutAResponse")
	void addGivesTheReasonWhenTheFirstPageHasNoPageArrayThatTheEngineCanUse(String description, ReceivedResponse page,
			PageResult expected) {
		assertEquals(expected, pagesOf(ITEMS).add(page));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pagesWithoutAResponse")
	void addGivesTheReasonWhenALaterPageHasNoPageArrayThatTheEngineCanUse(String description, ReceivedResponse page,
			PageResult expected) {
		RequestedPages pages = pagesOf(ITEMS);
		assertInstanceOf(PageResult.Next.class, pages.add(page("{ \"items\": [ 1 ] }", "true")));

		assertEquals(expected, pages.add(page));
	}

	/** Each argument: a description, the page and its result. A body can have 1,000 levels. */
	static Stream<Arguments> pagesWithoutAResponse() {
		return Stream.of(
				arguments("XML", ofType("application/xml", "<items><id>1</id></items>"), new PageResult.UnknownFormat()),
				arguments("a text", ofType("text/plain", "[ 1 ]"), new PageResult.UnknownFormat()),
				arguments("no media type", new ReceivedResponse(200, Map.of(), "[ 1 ]"), new PageResult.UnknownFormat()),
				arguments("a JSON media type and incorrect JSON", ofType(JSON, "{ \"items\": [ 1, "),
						new PageResult.UnknownFormat()),
				arguments("1,001 levels", ResponseFixture.jsonOfLevels(1_001), new PageResult.AboveLimit()),
				arguments("an error condition that applies", page("{ \"error\": \"locked\", \"items\": [ 2 ] }", "true"),
						new PageResult.ConditionApplies(new ConditionsResult.Applies(List.of("body.$.error")))),
				arguments("an error condition that applies to the last page",
						page("{ \"error\": \"locked\", \"items\": [] }", "false"),
						new PageResult.ConditionApplies(new ConditionsResult.Applies(List.of("body.$.error")))));
	}

	/** The error condition tells more about the cause than the format of the page. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("otherFormatsWithAnErrorCondition")
	void addGivesTheErrorConditionWhenItAppliesToAPageThatIsNoJson(String description, ErrorCondition condition,
			ReceivedResponse page, List<String> paths) {
		assertEquals(new PageResult.ConditionApplies(new ConditionsResult.Applies(paths)),
				pagesOf(ITEMS, condition).add(page));
	}

	/** Each argument: a description, the condition, the page, and the paths that the message can name. */
	static Stream<Arguments> otherFormatsWithAnErrorCondition() {
		return Stream.of(
				arguments("a text with the text of contains", new ErrorCondition(null, null, null, "failed"),
						ofType("text/plain", "The export failed."), List.of()),
				arguments("XML with the value of a header",
						new ErrorCondition("header.$['X-State']", null, "failed", null),
						new ReceivedResponse(200,
								Map.of("Content-Type", List.of("application/xml"), "X-State", List.of("failed")),
								"<items><id>1</id></items>"),
						List.of("header.$['X-State']")));
	}

	/** @param items the path of the page array */
	private static RequestedPages pagesOf(String items) {
		return pagesOf(items, exists("body.$.error"));
	}

	/**
	 * @param items     the path of the page array
	 * @param condition the error condition of the operation for the status code 200
	 */
	private static RequestedPages pagesOf(String items, ErrorCondition condition) {
		Pagination pagination = new Pagination("page", "page", null, null, null, items, null, "header.$.x-more");
		return new RequestedPages(new PagedResponse(
				new Operation("getItems", null, null, new Request("GET", "{url}/items", List.of(), List.of(), null),
						pagination, List.of(response("200", condition))),
				1, RunFixture.DEFAULT_LIMITS, EVALUATION_THREADS));
	}

	/** @return the values of each header {@code Content-Type}, whatever the case of its name is */
	private static List<String> contentTypesOf(ReceivedResponse response) {
		return response.headers()
			.entrySet()
			.stream()
			.filter(header -> header.getKey().equalsIgnoreCase("Content-Type"))
			.flatMap(header -> header.getValue().stream())
			.toList();
	}

	/** @param more {@code false} for the last page */
	private static ReceivedResponse page(String body, String more) {
		return new ReceivedResponse(200, Map.of("Content-Type", List.of(JSON), "X-More", List.of(more)), body);
	}

	/** @return a page with 10 numbers, each 1 larger than the one before it */
	private static String bodyOf10From(int first) {
		List<String> numbers = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			numbers.add(String.valueOf(first + i));
		}
		return "{ \"items\": [ " + String.join(", ", numbers) + " ] }";
	}

}
