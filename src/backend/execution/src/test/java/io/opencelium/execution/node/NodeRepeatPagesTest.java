package io.opencelium.execution.node;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.DEFAULT_MAX_PAGES;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The list has 5 elements in pages of 2. Each next request for a page gets the next response of the test, whatever page
/// it asks for, so only the URLs show which page the node repeats.
@Timeout(60)
class NodeRepeatPagesTest {

	private static final Pagination BY_OFFSET = new Pagination("offset", "startAt", null, null, null, "body.$.items",
			"body.$.total", null);

	private static final Pagination BY_CURSOR = new Pagination("cursor", "cursor", null, null, "body.$.next",
			"body.$.items", null, null);

	private static final Pagination BY_LINK = new Pagination("link", null, null, null, "body.$.next", "body.$.items",
			null, null);

	private static final String FROM_0 = "\"request\": { \"query\": { \"startAt\": 0 } }";

	private static final String FROM_0_WITH_THE_TOKEN = """
			"request": { "query": { "startAt": 0 }, "header": { "Authorization": "{bearer}" } }""";

	private static final String LOGIN = "POST /login";

	private static final String FIRST = "GET /items?startAt=0";

	private static final String SECOND = "GET /items?startAt=2";

	private static final String THIRD = "GET /items?startAt=4";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final FakeWait wait = new FakeWait(clock);

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswerTheLogin() {
		externalSystem.resetAll();
		externalSystem
			.stubFor(post("/login").willReturn(json(200, "{ \"token\": \"Token-" + UUID.randomUUID() + "\" }")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("kindsOfLists")
	void sendRepeatsOnlyTheSecondPageAndGivesEachElement1TimeWhenThisPageGets503(String kind, Pagination pagination,
			String fields, List<String> pages, List<String> expected) {
		answerInOrder(json(200, pages.get(0)), busy(), json(200, pages.get(1)), json(200, pages.get(2)));

		NodeResult result = execute(fields, pagination, 2);

		assertAllItems(result);
		assertEquals(1, result.repeats());
		assertEquals(expected, requestsAtTheExternalSystem());
		assertEquals(List.of(Duration.ofSeconds(5)), wait.lengths());
	}

	/// Each argument: the paging kind, the pagination, the fields of the node, the 3 pages and the expected requests.
	static Stream<Arguments> kindsOfLists() {
		return Stream.of(
				arguments("offset", BY_OFFSET, FROM_0, List.of(page("1, 2"), page("3, 4"), page("5")),
						List.of(FIRST, SECOND, SECOND, THIRD)),
				arguments("cursor", BY_CURSOR, "\"request\": {}",
						List.of(pageBefore("b", "1, 2"), pageBefore("c", "3, 4"), page("5")),
						List.of("GET /items", "GET /items?cursor=b", "GET /items?cursor=b", "GET /items?cursor=c")),
				arguments("link", BY_LINK, "\"request\": {}",
						List.of(pageBefore("/items?page=2", "1, 2"), pageBefore("/items?page=3", "3, 4"), page("5")),
						List.of("GET /items", "GET /items?page=2", "GET /items?page=2", "GET /items?page=3")));
	}

	@Test
	void sendGivesEachPageItsOwnTriesAndTheFirstWaitWhen2PagesGet503() {
		answerInOrder(busy(), json(200, page("1, 2")), busy(), json(200, page("3, 4")), json(200, page("5")));

		NodeResult result = execute(FROM_0, BY_OFFSET, 2);

		assertAllItems(result);
		assertEquals(2, result.repeats());
		assertEquals(List.of(FIRST, FIRST, SECOND, SECOND, THIRD), requestsAtTheExternalSystem());
		assertEquals(List.of(Duration.ofSeconds(5), Duration.ofSeconds(5)), wait.lengths());
	}

	/// A later node could take a part of the list for the full list.
	@Test
	void sendGivesTheFailedPageWithoutAReadableResponseWhenItGets503InEachTry() {
		answerInOrder(busy(), busy(), json(200, page("1, 2")), busy(), busy(), busy());

		NodeResult result = execute(FROM_0, BY_OFFSET, 3);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.STATUS_CODE, failed.code()),
				() -> assertEquals(503, failed.statusCode()),
				() -> assertEquals(Optional.empty(), failed.readableResponse()),
				() -> assertEquals(4, failed.repeats(), "the repeats of the 2 pages"),
				() -> assertTrue(Pattern.compile("\\b3\\b").matcher(failed.message()).find(),
						"the number of tries of the page in " + failed.message()));
		assertEquals(List.of(FIRST, FIRST, FIRST, SECOND, SECOND, SECOND), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesDoneWhenOnlyTheRepeatMakesTheRequestsMoreThanTheLimitOfThePages() {
		answerInOrder(json(200, page("1, 2")), busy(), json(200, page("3, 4")), json(200, page("5")));

		assertAllItems(execute(FROM_0, BY_OFFSET, 2, 3));
	}

	@Test
	void sendSendsTheStepsAgain1TimeForEachPageWhenEachRepeatOf2PagesGets401() {
		answerInOrder(json(200, page("1, 2")), busy(), json(401, "{}"), json(200, page("3, 4")), busy(),
				json(401, "{}"), json(200, page("5")));

		NodeResult result = execute(FROM_0_WITH_THE_TOKEN, BY_OFFSET, 2);

		assertAllItems(result);
		assertEquals(2, result.repeats(), "the repeats without the ones after 401");
		assertEquals(List.of(LOGIN, FIRST, SECOND, SECOND, LOGIN, SECOND, THIRD, THIRD, LOGIN, THIRD),
				requestsAtTheExternalSystem());
	}

	private NodeResult execute(String fields, Pagination pagination, int maxAttempts) {
		return execute(fields, pagination, maxAttempts, DEFAULT_MAX_PAGES);
	}

	private NodeResult execute(String fields, Pagination pagination, int maxAttempts, int maxPages) {
		NodeInput node = node("getItems_1", operationOf("GET", "{url}/items", fields), RunFixture.DEFAULT_LIMITS,
				maxPages, NodeConnectorFixture.aConnector(systemUrl()).withPagination(pagination).build());
		return sendWithRepeats(action, withRetry(node, maxAttempts, 5), List.of(), new FakeRunValues(),
				new RunKeptValues(clock), FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()),
				wait);
	}

	private static void assertAllItems(NodeResult result) {
		String body = assertInstanceOf(NodeResult.Done.class, result).response().body();
		assertEquals(List.of(1, 2, 3, 4, 5), ((Map<?, ?>) JsonFixture.valueOf(body)).get("items"));
	}

	private static String page(String items) {
		return "{ \"items\": [ " + items + " ], \"total\": 5, \"next\": null }";
	}

	private static String pageBefore(String next, String items) {
		return "{ \"items\": [ " + items + " ], \"total\": 5, \"next\": \"" + next + "\" }";
	}

	private static void answerInOrder(ResponseDefinitionBuilder... responses) {
		String before = Scenario.STARTED;
		for (int i = 0; i < responses.length; i++) {
			String after = "after the response " + i;
			externalSystem.stubFor(get(urlPathEqualTo("/items")).inScenario("pages")
				.whenScenarioStateIs(before)
				.willSetStateTo(after)
				.willReturn(responses[i]));
			before = after;
		}
	}

	private static ResponseDefinitionBuilder busy() {
		return json(503, "{ \"error\": \"busy\" }");
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()))
			.stream()
			.map(request -> request.getMethod() + " " + request.getUrl())
			.toList();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
