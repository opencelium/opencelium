package io.opencelium.execution.paging;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.paging.PageResult.Last;
import io.opencelium.execution.paging.PageResult.NextCursor;
import io.opencelium.execution.paging.PageResult.RepeatedPage;
import io.opencelium.execution.paging.PageResult.TooLongValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.RequestedPages;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The next value and the last page of a list with the paging kind {@code cursor}. The next value is the value at
 * {@code next} in the response, and it stays as it is.
 * <p>
 * A page is the last one when its page array is empty, when {@code more} gives {@code false}, when the array elements
 * of all pages are {@code total} or more, or when {@code next} gives no value, {@code null} or an empty text. The next
 * value of the last page has no effect. On another page, a cursor that a request of the list already used ends the list
 * without a response, because the list would repeat its pages.
 */
@Timeout(30)
class PageCursorTest {

	private static final Pagination IN_THE_BODY = pagination("body.$.next", "body.$.items", "body.$.total",
			"body.$.more");

	private static final Pagination IN_HEADERS = pagination("header.$.x-continuation", "body.$.items",
			"header.$.x-total-count", "header.$.x-more");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void addGivesTheCursorOfEachPageWhenThePageIsNotTheLastOne() {
		RequestedPages pages = pagesOf(IN_THE_BODY);

		assertEquals(new NextCursor("c2"), pages.add(json("{ \"items\": [ 1, 2 ], \"next\": \"c2\" }")));
		assertEquals(new NextCursor("c3"), pages.add(json("{ \"items\": [ 3 ], \"next\": \"c3\" }")));
		assertEquals(new NextCursor("b1"), pages.add(json("{ \"items\": [ 4, 5 ], \"next\": \"b1\" }")));
	}

	/** The external system alone knows what a cursor means. Only an empty text ends the list. */
	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "{token}", "\\{token}", "{#getItems_1.rs.body.$.next}", "{##next}", ":id",
			"a+b/c==&d=1#e", "%7Btoken%7D", "0", "null", "false", "Größe 7" })
	void addGivesTheTextOfTheCursorWithoutAChangeWhenTheTextHasASpecialForm(String cursor) {
		assertEquals(new NextCursor(cursor),
				pagesOf(IN_THE_BODY).add(json("{ \"items\": [ 1 ], \"next\": " + jsonOf(cursor) + " }")));
	}

	@Test
	void addGivesANumberWhenTheCursorIsANumber() {
		NextCursor next = assertInstanceOf(NextCursor.class,
				pagesOf(IN_THE_BODY).add(json("{ \"items\": [ 1 ], \"next\": 4711 }")));

		assertEquals("4711", jsonOf(next.value()));
	}

	/** The case of a header name is not important. The body has another {@code next} without a meaning. */
	@Test
	void addGivesTheCursorOfTheHeaderWhenThePathReadsAHeader() {
		RequestedPages pages = pagesOf(IN_HEADERS);

		assertEquals(new NextCursor("c2"), pages.add(new ReceivedResponse(200,
				Map.of("Content-Type", List.of("application/json"), "X-Continuation", List.of("c2")),
				"{ \"items\": [ 1, 2 ], \"next\": \"other\" }")));
		assertInstanceOf(Last.class, pages.add(json("{ \"items\": [ 3 ], \"next\": \"other\" }")));
	}

	/** Such a response gives a cursor for each page, also for the last one. */
	@Test
	void addGivesTheCursorUntilMoreIsFalseWhenThePathsAreInOtherObjects() {
		String repositories = "body.$.data.viewer.repositories.";
		RequestedPages pages = pagesOf(pagination(repositories + "pageInfo.endCursor", repositories + "nodes", null,
				repositories + "pageInfo.hasNextPage"));
		String page = """
				{ "data": { "viewer": { "repositories": {
				  "nodes": [ { "name": "%s" } ], "pageInfo": { "endCursor": "%s", "hasNextPage": %s } } } } }""";

		assertEquals(new NextCursor("Y3Vyc29yOjE="), pages.add(json(page.formatted("core", "Y3Vyc29yOjE=", "true"))));
		Last last = assertInstanceOf(Last.class, pages.add(json(page.formatted("worker", "Y3Vyc29yOjI=", "false"))));

		assertEquals(valueOf("""
				{ "data": { "viewer": { "repositories": {
				  "nodes": [ { "name": "core" }, { "name": "worker" } ],
				  "pageInfo": { "endCursor": "Y3Vyc29yOjE=", "hasNextPage": true } } } } }"""),
				valueOf(last.response().body()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("lastPages")
	void addGivesTheLastPageWhen1ConditionIsTrue(String description, ReceivedResponse page) {
		assertInstanceOf(Last.class, pagesOf(IN_THE_BODY).add(page));
	}

	/** Each argument: a description and the first page. */
	static Stream<Arguments> lastPages() {
		return Stream.of(arguments("no next value", json("{ \"items\": [ 1, 2 ] }")),
				arguments("no next value, and more is true", json("{ \"items\": [ 1, 2 ], \"more\": true }")),
				arguments("no next value, and total is larger", json("{ \"items\": [ 1, 2 ], \"total\": 5 }")),
				arguments("null as the next value", json("{ \"items\": [ 1, 2 ], \"next\": null }")),
				arguments("an empty text as the next value", json("{ \"items\": [ 1, 2 ], \"next\": \"\" }")),
				arguments("an empty page array", json("{ \"items\": [], \"next\": \"c2\" }")),
				arguments("null as the page array", json("{ \"items\": null, \"next\": \"c2\" }")),
				arguments("no page array", json("{ \"next\": \"c2\" }")),
				arguments("more is false", json("{ \"items\": [ 1, 2 ], \"next\": \"c2\", \"more\": false }")),
				arguments("more is the text false",
						json("{ \"items\": [ 1, 2 ], \"next\": \"c2\", \"more\": \"false\" }")),
				arguments("total is the number of the elements",
						json("{ \"items\": [ 1, 2 ], \"next\": \"c2\", \"total\": 2 }")),
				arguments("total is smaller than the number of the elements",
						json("{ \"items\": [ 1, 2 ], \"next\": \"c2\", \"total\": 1 }")),
				arguments("no body and no media type", ResponseFixture.withoutBody()),
				arguments("an empty body with the media type of JSON", json("")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"more\": true", "\"more\": \"true\"", "\"more\": null", "\"total\": 3",
			"\"total\": null", "\"total\": -1", "\"total\": \"many\"" })
	void addGivesTheCursorWhenNoConditionIsTrue(String member) {
		assertEquals(new NextCursor("c2"),
				pagesOf(IN_THE_BODY).add(json("{ \"items\": [ 1, 2 ], \"next\": \"c2\", " + member + " }")));
	}

	/** A cursor is no number of elements, so also the cursor 9 does not reach the total 4. */
	@Test
	void addComparesTotalWithTheElementsOfAllPagesWhenThePagesHaveATotal() {
		RequestedPages pages = pagesOf(IN_THE_BODY);

		assertEquals(new NextCursor("9"), pages.add(json("{ \"items\": [ 1, 2 ], \"next\": \"9\", \"total\": 4 }")));
		assertInstanceOf(Last.class, pages.add(json("{ \"items\": [ 3, 4 ], \"next\": \"10\", \"total\": 4 }")));
	}

	/** Some external systems give the cursor of the last page again at the end of the list. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"items\": [ 3 ], \"more\": false", "\"items\": [ 3 ], \"total\": 3", "\"items\": []" })
	void addGivesTheLastPageWhenOnlyTheLastPageRepeatsACursor(String members) {
		RequestedPages pages = pagesOf(IN_THE_BODY);
		assertEquals(new NextCursor("c2"), pages.add(json("{ \"items\": [ 1, 2 ], \"next\": \"c2\" }")));

		assertInstanceOf(Last.class, pages.add(json("{ " + members + ", \"next\": \"c2\" }")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("repeatedCursors")
	void addGivesTheRepeatedPageWhenARequestOfTheListAlreadyUsedTheCursor(String description, Object start,
			List<String> cursors) {
		RequestedPages pages = pagesOf(IN_THE_BODY, start);
		for (String cursor : cursors.subList(0, cursors.size() - 1)) {
			assertInstanceOf(NextCursor.class, pages.add(pageWithNext(cursor)));
		}

		assertEquals(new RepeatedPage(), pages.add(pageWithNext(cursors.getLast())));
	}

	/**
	 * Each argument: a description, the cursor of the first request, and the JSON text of the cursor in each page. The
	 * full text of {@code 1E+999999999} needs 1 GB.
	 */
	static Stream<Arguments> repeatedCursors() {
		return Stream.of(arguments("the cursor of the page before", null, List.of("\"c2\"", "\"c2\"")),
				arguments("the cursor of an earlier page", null, List.of("\"c2\"", "\"c3\"", "\"c4\"", "\"c2\"")),
				arguments("the start value in the first page", "c1", List.of("\"c1\"")),
				arguments("the start value in a later page", "c1", List.of("\"c2\"", "\"c1\"")),
				arguments("a number", null, List.of("4711", "4712", "4711")),
				arguments("a number with a very large exponent", null, List.of("1E+999999999", "1E+999999999")),
				arguments("a list", null,
						List.of("[ 1463538857, \"a7\" ]", "[ 7, \"b1\" ]", "[ 1463538857, \"a7\" ]")),
				arguments("an object", null,
						List.of("{ \"id\": 7, \"key\": [ 1 ] }", "{ \"id\": 7, \"key\": [ 1 ] }")));
	}

	/** Each cursor is another list or another object than the ones before it. */
	@Test
	void addGivesTheCursorWhenAListOrAnObjectHasOtherElements() {
		RequestedPages pages = pagesOf(IN_THE_BODY);
		for (String cursor : List.of("[1463538857,\"a7\"]", "[1463538858,\"a7\"]", "[\"a7\",1463538857]",
				"[1463538857]", "{\"id\":7}", "{\"id\":8}")) {
			NextCursor next = assertInstanceOf(NextCursor.class, pages.add(pageWithNext(cursor)), cursor);

			assertEquals(cursor, jsonOf(next.value()));
		}
	}

	/** The case of the letters makes 2 cursors different. */
	@Test
	void addGivesTheCursorWhenItIsAlmostTheSameAsAnEarlierOne() {
		RequestedPages pages = pagesOf(IN_THE_BODY, "abc");

		assertEquals(new NextCursor("abC"), pages.add(pageWithNext("\"abC\"")));
		assertEquals(new NextCursor("abc "), pages.add(pageWithNext("\"abc \"")));
	}

	/** The JSON text of a cursor has 65,536 characters or less. A list of empty objects needs much memory for its text. */
	@Test
	void addGivesTheTooLongValueOnlyWhenTheJsonTextOfTheCursorIsAboveTheLimit() {
		String listAtTheLimit = "[" + "{},".repeat(21_844) + "{}]";
		String listAboveTheLimit = "[" + "{},".repeat(21_845) + "{}]";

		assertAll(
				() -> assertEquals(new NextCursor("a".repeat(65_534)),
						pagesOf(IN_THE_BODY).add(pageWithNext("\"" + "a".repeat(65_534) + "\""))),
				() -> assertEquals(new TooLongValue(),
						pagesOf(IN_THE_BODY).add(pageWithNext("\"" + "a".repeat(65_535) + "\""))),
				() -> assertInstanceOf(NextCursor.class, pagesOf(IN_THE_BODY).add(pageWithNext(listAtTheLimit))),
				() -> assertEquals(new TooLongValue(), pagesOf(IN_THE_BODY).add(pageWithNext(listAboveTheLimit))));
	}

	/** 2 cursors are compared with 1 text for all forms of a number, but the limit is for the text of the number itself. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "7", "1000", "1.50", "2E5" })
	void addCountsTheCharactersOfTheNumberItselfWhenTheCursorIsAListOfNumbers(String number) {
		String list = "[" + (number + ",").repeat(9_999) + number;
		String listAtTheLimit = list + ",\"" + "a".repeat(65_536 - list.length() - 4) + "\"]";
		String listAboveTheLimit = list + ",\"" + "a".repeat(65_536 - list.length() - 3) + "\"]";

		assertAll(() -> assertEquals(65_536, listAtTheLimit.length()),
				() -> assertInstanceOf(NextCursor.class, pagesOf(IN_THE_BODY).add(pageWithNext(listAtTheLimit))),
				() -> assertEquals(new TooLongValue(), pagesOf(IN_THE_BODY).add(pageWithNext(listAboveTheLimit))));
	}

	/** The other members of the body are the ones of the first page, also the first next value. */
	@Test
	void addGivesTheElementsOfAllPagesWhenALaterPageHasNoNextValue() {
		RequestedPages pages = pagesOf(IN_THE_BODY);
		pages.add(json("{ \"id\": 7, \"items\": [ 1, 2 ], \"next\": \"c2\" }"));
		pages.add(json("{ \"id\": 8, \"items\": [ 3, 4 ], \"next\": \"c3\" }"));

		Last last = assertInstanceOf(Last.class, pages.add(new ReceivedResponse(203,
				Map.of("Content-Type", List.of("application/json"), "X-Request-Id", List.of("r-3")),
				"{ \"id\": 9, \"items\": [ 5 ] }")));

		assertAll(
				() -> assertEquals(valueOf("{ \"id\": 7, \"items\": [ 1, 2, 3, 4, 5 ], \"next\": \"c2\" }"),
						valueOf(last.response().body())),
				() -> assertEquals(203, last.response().statusCode()),
				() -> assertEquals(List.of("r-3"), last.response().headers().get("X-Request-Id")));
	}

	/** A log line shows a record, and a cursor is a value of the external system. */
	@Test
	void toStringShowsNoCursorWhenAPageGivesOne() {
		assertFalse(new NextCursor(HIDDEN).toString().contains(HIDDEN));
	}

	/** @return the pages of a list whose first request has no cursor */
	private static RequestedPages pagesOf(Pagination pagination) {
		return pagesOf(pagination, null);
	}

	private static RequestedPages pagesOf(Pagination pagination, Object start) {
		return new RequestedPages(PagedResponse.ofCursor(operationWith(pagination), start, RunFixture.DEFAULT_LIMITS,
				EVALUATION_THREADS));
	}

	private static Operation operationWith(Pagination pagination) {
		return new Operation("getItems", null, null, new Request("GET", "{url}/items", List.of(), List.of(), null),
				pagination, List.of(response("200")));
	}

	private static Pagination pagination(String next, String items, String total, String more) {
		return new Pagination("cursor", "cursor", null, null, next, items, total, more);
	}

	/** @param next the JSON text of the next value */
	private static ReceivedResponse pageWithNext(String next) {
		return json("{ \"items\": [ 1 ], \"next\": " + next + " }");
	}

}
