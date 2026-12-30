package io.opencelium.execution.paging;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.paging.PageResult.AnotherAddress;
import io.opencelium.execution.paging.PageResult.Last;
import io.opencelium.execution.paging.PageResult.NextUrl;
import io.opencelium.execution.paging.PageResult.RepeatedPage;
import io.opencelium.execution.paging.PageResult.TooLongValue;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.ReceivedResponse;
import io.opencelium.execution.testsupport.fixture.RequestedPages;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertAllocatesLessThan;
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
 * The next value and the last page of a list with the paging kind {@code link}. The next value is the URL at
 * {@code next} in the response. A relative URL is resolved against the URL of the request of its page. The path
 * {@code header.$.link.next} gives the URL of the link with the relation type {@code next} in the {@code Link} headers.
 * <p>
 * The next URL has the scheme, the host and the port of the first request, after a relative URL is resolved. Each other
 * URL ends the list without a response. So does a URL that a request of the list already used, because the list would
 * repeat its pages. The ends of a list are the ones of the paging kind {@code cursor}, and the next URL of the last
 * page has no effect.
 * <p>
 * The request of the first page is {@code GET https://api.example.com/v1/items/list?limit=2}.
 */
@Timeout(30)
class PageLinkTest {

	private static final URI FIRST = URI.create("https://api.example.com/v1/items/list?limit=2");

	private static final Pagination IN_THE_BODY = pagination("body.$.next", "body.$.items");

	private static final Pagination IN_THE_LINK_HEADER = pagination("header.$.link.next", "body.$");

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@Test
	void addGivesTheUrlOfEachPageWhenThePageIsNotTheLastOne() {
		RequestedPages pages = pagesOf(pagination("body.$['@odata.nextLink']", "body.$.value"));

		assertEquals(nextUrl("https://api.example.com/v1/items/list?limit=2&$skip=2"), pages.add(json("""
				{ "value": [ 1, 2 ], "@odata.nextLink": "https://api.example.com/v1/items/list?limit=2&$skip=2" }""")));
		assertEquals(nextUrl("https://api.example.com/v1/items/list?limit=2&$skip=4"), pages.add(json("""
				{ "value": [ 3, 4 ], "@odata.nextLink": "https://api.example.com/v1/items/list?limit=2&$skip=4" }""")));
		assertInstanceOf(Last.class, pages.add(json("{ \"value\": [ 5 ] }")));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/v2/items?page=2, https://api.example.com/v2/items?page=2",
			"page2?limit=2, https://api.example.com/v1/items/page2?limit=2",
			"?page=2, https://api.example.com/v1/items/list?page=2",
			"../archive?page=2, https://api.example.com/v1/archive?page=2",
			"./list?page=2, https://api.example.com/v1/items/list?page=2",
			"//api.example.com/v1/items?page=2, https://api.example.com/v1/items?page=2" })
	void addResolvesTheUrlAgainstTheUrlOfTheRequestWhenItIsRelative(String next, String expected) {
		assertEquals(nextUrl(expected), pagesOf(IN_THE_BODY).add(pageWithNext(next)));
	}

	@Test
	void addResolvesTheUrlAgainstTheUrlOfItsPageWhenThePageIsNotTheFirstOne() {
		RequestedPages pages = pagesOf(IN_THE_BODY);

		assertEquals(nextUrl("https://api.example.com/archive/2026?page=2"),
				pages.add(pageWithNext("/archive/2026?page=2")));
		assertEquals(nextUrl("https://api.example.com/archive/2025?page=1"), pages.add(pageWithNext("2025?page=1")));
		assertEquals(nextUrl("https://api.example.com/archive/2025?page=2"), pages.add(pageWithNext("?page=2")));
	}

	/**
	 * Only the URLs of the external system stay in the memory. The first request had the URL
	 * {@code https://api.example.com/v1/items/list?limit=2}, and now it has another one.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "?page=2 ?page=3, https://api.example.com/v2/teams/all?page=3",
			"list2?page=2 list2?page=3, https://api.example.com/v2/teams/list2?page=3",
			"list2?page=2 ?page=3, https://api.example.com/v2/teams/list2?page=3",
			"?page=2 list2, https://api.example.com/v2/teams/list2",
			"more/2 3 4, https://api.example.com/v2/teams/more/4",
			"more/2 ?after=a/b 3, https://api.example.com/v2/teams/more/3",
			"list2?after=a/b 3, https://api.example.com/v2/teams/3",
			"../archive/2 3, https://api.example.com/v2/archive/3", ".. 3, https://api.example.com/v2/3",
			"list2#a/b 3?page=4#c, https://api.example.com/v2/teams/3?page=4",
			"more/2 /archive/list?page=3 ?page=4, https://api.example.com/archive/list?page=4",
			"more/2 https://api.example.com/archive?page=3, https://api.example.com/archive?page=3",
			"more/2 //api.example.com/archive/2 3, https://api.example.com/archive/3",
			"./list2?page=2 ./list2?page=3, https://api.example.com/v2/teams/list2?page=3",
			"../x/b?p=2 ../x/b?p=3 ../x/b?p=4, https://api.example.com/v2/x/b?p=4",
			"../../../a ../b, https://api.example.com/b", "../../../a ../b ../../c, https://api.example.com/c",
			"more/2 ../../../../a/b ../../../c/d 3, https://api.example.com/c/3",
			"more/2 .. ?page=3 4, https://api.example.com/v2/teams/4",
			"a//b ../c 3, https://api.example.com/v2/teams/a/3",
			"more/2 x/../..//b 3, https://api.example.com/v2/teams//3",
			"more/2 /x/..//b 3, https://api.example.com//3", "a/2 3 ./b:c, https://api.example.com/v2/teams/a/b:c",
			"https://api.example.com:443/a/b?page=2 ../c 3 ?page=4, https://api.example.com:443/3?page=4" })
	void nextUrlGivesTheUrlOfTheNextPageWhenTheUrlOfTheFirstRequestChanged(String next, String expected) {
		RequestedPages pages = pagesOf(IN_THE_BODY);
		for (String url : next.split(" ")) {
			NextUrl ofThePage = assertInstanceOf(NextUrl.class, pages.add(pageWithNext(url)));
			assertEquals(Optional.of(ofThePage.url()), pages.nextUrl(FIRST), "the URL without a change");
		}

		assertEquals(Optional.of(URI.create(expected)),
				pages.nextUrl(URI.create("https://api.example.com/v2/teams/all?limit=2")));
	}

	/** The path of a node can end with 2 dots. The first next URL resolves them, and a later one starts after that. */
	@Test
	void nextUrlGivesTheUrlOfTheNextPageWhenTheUrlOfTheNodeEndsWith2Dots() {
		RequestedPages pages = pagesOf(IN_THE_BODY, URI.create("https://api.example.com/v1/items/.."));

		assertEquals(nextUrl("https://api.example.com/v1/?page=2"), pages.add(pageWithNext("?page=2")));
		assertEquals(nextUrl("https://api.example.com/v1/3"), pages.add(pageWithNext("3")));
		assertEquals(nextUrl("https://api.example.com/v1/4"), pages.add(pageWithNext("4")));
		assertEquals(nextUrl("https://api.example.com/v1/4?page=5"), pages.add(pageWithNext("?page=5")));
	}

	/**
	 * An external system can give each of 10,000 pages a long next URL. With the text of each page, each request would
	 * go through all of them.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "?page=", "./list2?page=", "../items?page=", "../v1/items?page=", "../../../archive?page=",
			"/v1/../items?page=", "https://api.example.com/v1/items?page=" })
	void nextUrlNeedsLittleMemoryWhenManyPagesGaveANextUrl(String next) {
		RequestedPages pages = pagesOf(IN_THE_BODY);
		for (int page = 2; page <= 3_000; page++) {
			assertInstanceOf(NextUrl.class, pages.add(pageWithNext(next + page)));
		}

		assertAllocatesLessThan(50_000, () -> pages.nextUrl(FIRST));
	}

	/**
	 * An external system often gives a cursor in its URL. An escape sequence and a plus sign have a meaning there. A
	 * request has no fragment.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/items?after={token}, https://api.example.com/items?after=%7Btoken%7D",
			"/items/{token}/:id?after=2, https://api.example.com/items/%7Btoken%7D/:id?after=2",
			"/items?after=a%2Bb%3D%3D, https://api.example.com/items?after=a%2Bb%3D%3D",
			"/items?after=a+b/c==, https://api.example.com/items?after=a+b/c==",
			"/items?after=%7Btoken%7D, https://api.example.com/items?after=%7Btoken%7D",
			"/items?after=Router 7, https://api.example.com/items?after=Router%207",
			"/items?page=2#top, https://api.example.com/items?page=2" })
	void addEncodesOnlyTheCharactersThatAUrlDoesNotPermitWhenTheUrlHasSpecialCharacters(String next,
			String expected) {
		NextUrl url = assertInstanceOf(NextUrl.class, pagesOf(IN_THE_BODY).add(pageWithNext(next)));

		assertEquals(expected, url.url().toString());
	}

	/** Without a port, the default port of the scheme applies. The case of a scheme and of a host is not important. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://api.example.com:443/v1/items?page=2", "HTTPS://API.Example.COM/v1/items?page=2" })
	void addGivesTheUrlWhenItsAddressHasAnotherFormOfTheSameAddress(String next) {
		NextUrl url = assertInstanceOf(NextUrl.class, pagesOf(IN_THE_BODY).add(pageWithNext(next)));

		assertAll(() -> assertEquals("/v1/items", url.url().getRawPath()),
				() -> assertEquals("page=2", url.url().getRawQuery()));
	}

	/**
	 * The request carries the credentials of the connector. A character that a URL does not permit before its path gives no
	 * address, because 2 readers of the URL can then find 2 hosts in it.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://other.example.com/v1/items?page=2",
			"https://api.example.com:8443/v1/items?page=2", "http://api.example.com/v1/items?page=2",
			"http://api.example.com:443/v1/items?page=2", "//other.example.com/v1/items?page=2",
			"https://api.example.com.other.example/v1/items?page=2",
			"https://api.example.com@other.example.com/v1/items?page=2",
			"https://api.example.com:443@other.example.com/v1/items?page=2",
			"https://other.example.com\\@api.example.com/v1/items?page=2", "ftp://api.example.com/v1/items?page=2",
			"mailto:ada@api.example.com", "https:///v1/items?page=2" })
	void addGivesAnotherAddressWhenTheUrlDoesNotHaveTheAddressOfTheFirstRequest(String next) {
		assertEquals(new AnotherAddress(), pagesOf(IN_THE_BODY).add(pageWithNext(next)));
	}

	/** A URL is no safe place for a credential, also when its address is the one of the first request. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://ada:hidden4711@api.example.com/v1/items?page=2",
			"https://ada@api.example.com/v1/items?page=2", "//ada@api.example.com/v1/items?page=2" })
	void addGivesAnotherAddressWhenTheUrlHasAUsernameOrAPassword(String next) {
		assertEquals(new AnotherAddress(), pagesOf(IN_THE_BODY).add(pageWithNext(next)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "2", "true", "{ \"href\": \"/items?page=2\" }", "[ \"/items?page=2\" ]" })
	void addGivesAnotherAddressWhenTheNextValueIsNoText(String next) {
		assertEquals(new AnotherAddress(),
				pagesOf(IN_THE_BODY).add(json("{ \"items\": [ 1 ], \"next\": " + next + " }")));
	}

	@Test
	void addGivesAnotherAddressWhenOnlyALaterPageGivesAUrlWithAnotherAddress() {
		RequestedPages pages = pagesOf(IN_THE_BODY);
		assertInstanceOf(NextUrl.class, pages.add(pageWithNext("?page=2")));

		assertEquals(new AnotherAddress(), pages.add(pageWithNext("//other.example.com/v1/items?page=3")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("lastPages")
	void addGivesTheLastPageWhen1ConditionIsTrue(String description, ReceivedResponse page) {
		assertInstanceOf(Last.class, pagesOf(IN_THE_BODY).add(page));
	}

	/** Each argument: a description and the first page. */
	static Stream<Arguments> lastPages() {
		return Stream.of(arguments("no next value", json("{ \"items\": [ 1, 2 ], \"more\": true }")),
				arguments("null as the next value", json("{ \"items\": [ 1, 2 ], \"next\": null }")),
				arguments("an empty text as the next value", json("{ \"items\": [ 1, 2 ], \"next\": \"\" }")),
				arguments("an empty page array", json("{ \"items\": [], \"next\": \"?page=2\" }")),
				arguments("more is false", json("{ \"items\": [ 1, 2 ], \"next\": \"?page=2\", \"more\": false }")),
				arguments("total is the number of the elements",
						json("{ \"items\": [ 1, 2 ], \"next\": \"?page=2\", \"total\": 2 }")),
				arguments("more is false, and the next URL has another address",
						json("{ \"items\": [ 1 ], \"next\": \"https://other.example.com/items\", \"more\": false }")),
				arguments("more is false, and the next URL is the one of the first request",
						json("{ \"items\": [ 1 ], \"next\": \"?limit=2\", \"more\": false }")),
				arguments("no body and no media type", ResponseFixture.withoutBody()));
	}

	@Test
	void addComparesTotalWithTheElementsOfAllPagesWhenThePagesHaveATotal() {
		RequestedPages pages = pagesOf(IN_THE_BODY);

		assertInstanceOf(NextUrl.class,
				pages.add(json("{ \"items\": [ 1, 2 ], \"next\": \"?page=2\", \"total\": 3 }")));
		assertInstanceOf(Last.class, pages.add(json("{ \"items\": [ 3 ], \"next\": \"?page=3\", \"total\": 3 }")));
	}

	/** The argument is the next value of each page. The last one names a URL that a request already used. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("repeatedUrls")
	void addGivesTheRepeatedPageWhenARequestOfTheListAlreadyUsedTheUrl(List<String> next) {
		RequestedPages pages = pagesOf(IN_THE_BODY);
		for (String url : next.subList(0, next.size() - 1)) {
			assertInstanceOf(NextUrl.class, pages.add(pageWithNext(url)));
		}

		assertEquals(new RepeatedPage(), pages.add(pageWithNext(next.getLast())));
	}

	static Stream<List<String>> repeatedUrls() {
		return Stream.of(List.of("/items?page=2", "/items?page=2"),
				List.of("/items?page=2", "/items?page=3", "/items?page=4", "/items?page=2"),
				List.of("/items?page=2", "https://api.example.com/items?page=2"),
				List.of("/items?page=2#a", "/items?page=2#b"),
				List.of("https://api.example.com/v1/items/list?limit=2"), List.of("?page=2", "?limit=2"));
	}

	/**
	 * The names of these headers and the relation types are not case-sensitive. A link with an anchor belongs to another
	 * resource.
	 */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("linkHeaders")
	void addGivesTheUrlOfTheLinkWithTheRelationTypeNextWhenThePathReadsTheLinkHeaders(String name,
			List<String> values, String expected) {
		assertEquals(nextUrl(expected), pagesOf(IN_THE_LINK_HEADER).add(pageWithLinks(name, values)));
	}

	/** Each argument: the name of the header, each of its values, and the next URL. */
	static Stream<Arguments> linkHeaders() {
		String page2 = "https://api.example.com/items?page=2";
		return Stream.of(arguments("Link", List.of("<https://api.example.com/items?page=2>; rel=\"next\""), page2),
				arguments("link", List.of("</items?page=2>; rel=\"next\""), page2),
				arguments("Link", List.of("</items?page=2>;rel=next"), page2),
				arguments("Link", List.of("</items?page=2> ; REL = \"Next\""), page2),
				arguments("Link", List.of("</items?page=1>; rel=\"prev\", </items?page=2>; rel=\"next\", "
						+ "</items?page=9>; rel=\"last\""), page2),
				arguments("Link", List.of("</items?page=9>; rel=\"last\"", "</items?page=2>; rel=\"next\""), page2),
				arguments("Link", List.of("</items?page=2>; rel=\"last next\""), page2),
				arguments("Link", List.of("</items?page=9>; rel=\"last\"; title=\"a, <b>; rel=\\\"next\\\"\", "
						+ "</items?page=2>; title=\"c; d\"; rel=\"next\""), page2),
				arguments("Link", List.of("</items?page=9>; rel=\"last\"; rel=\"next\", </items?page=2>; rel=\"next\""),
						page2),
				arguments("Link", List.of("</other?page=2>; rel=\"next\"; anchor=\"/other\", </items?page=2>; rel=\"next\""),
						page2),
				arguments("Link", List.of("</items?ids=1,2;3>; rel=\"next\""),
						"https://api.example.com/items?ids=1,2;3"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "</items?page=1>; rel=\"prev\", </items?page=1>; rel=\"first\"", "</items?page=2>",
			"</items?page=2>; rel=\"next-archive\"", "</other?page=2>; Anchor=\"/other\"; rel=\"next\"" })
	void addGivesTheLastPageWhenNoLinkHasTheRelationTypeNext(String links) {
		RequestedPages pages = pagesOf(IN_THE_LINK_HEADER);
		assertInstanceOf(NextUrl.class, pages.add(pageWithLinks("Link", List.of("</items?page=2>; rel=\"next\""))));

		Last last = assertInstanceOf(Last.class, pages.add(pageWithLinks("Link", List.of(links))));

		assertEquals(valueOf("[ 1, 2, 1, 2 ]"), valueOf(last.response().body()));
	}

	/**
	 * The encoded path and query have 65,536 characters or less, and the euro sign has 9 encoded characters. A long URL
	 * with a relative one after it would else give a large request for each small page.
	 */
	@Test
	void addGivesTheTooLongValueOnlyWhenTheEncodedPathAndQueryAreAboveTheLimit() {
		String atTheLimit = "/items?after=" + "\u20ac".repeat(7_280) + "aaa";
		RequestedPages pages = pagesOf(IN_THE_BODY);

		assertInstanceOf(NextUrl.class, pages.add(pageWithNext(atTheLimit)));
		assertEquals(new TooLongValue(), pages.add(pageWithNext(atTheLimit + "a")));
		assertEquals(new AnotherAddress(),
				pagesOf(IN_THE_BODY).add(pageWithNext("https://other.example.com" + atTheLimit + "a")));
	}

	/** The other members of the body are the ones of the first page, also the first next URL. */
	@Test
	void addGivesTheElementsOfAllPagesWhenALaterPageHasNoNextValue() {
		RequestedPages pages = pagesOf(IN_THE_BODY);
		pages.add(json("{ \"id\": 7, \"items\": [ 1, 2 ], \"next\": \"?page=2\" }"));
		pages.add(json("{ \"id\": 8, \"items\": [ 3, 4 ], \"next\": \"?page=3\" }"));

		Last last = assertInstanceOf(Last.class, pages.add(json("{ \"id\": 9, \"items\": [ 5 ] }")));

		assertEquals(valueOf("{ \"id\": 7, \"items\": [ 1, 2, 3, 4, 5 ], \"next\": \"?page=2\" }"),
				valueOf(last.response().body()));
	}

	/** A log line shows a record, and a next URL can hold a credential. */
	@Test
	void toStringShowsNoUrlWhenAPageGivesOne() {
		assertFalse(nextUrl("https://api.example.com/items?key=" + HIDDEN).toString().contains(HIDDEN));
	}

	private static RequestedPages pagesOf(Pagination pagination) {
		return pagesOf(pagination, FIRST);
	}

	private static RequestedPages pagesOf(Pagination pagination, URI first) {
		return new RequestedPages(PagedResponse.ofLink(
				new Operation("getItems", null, null, new Request("GET", "{url}/items", List.of(), List.of(), null),
						pagination, List.of(response("200"))),
				RunFixture.DEFAULT_LIMITS, EVALUATION_THREADS), first);
	}

	private static Pagination pagination(String next, String items) {
		return new Pagination("link", null, null, null, next, items, "body.$.total", "body.$.more");
	}

	private static NextUrl nextUrl(String url) {
		return new NextUrl(URI.create(url));
	}

	private static ReceivedResponse pageWithNext(String next) {
		return json("{ \"items\": [ 1 ], \"next\": " + jsonOf(next) + " }");
	}

	/** @return a page with 2 array elements, whose body is the page array */
	private static ReceivedResponse pageWithLinks(String name, List<String> values) {
		return new ReceivedResponse(200, Map.of("Content-Type", List.of("application/json"), name, values), "[ 1, 2 ]");
	}

}
