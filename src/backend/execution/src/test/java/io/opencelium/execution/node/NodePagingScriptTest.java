package io.opencelium.execution.node;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.MultiValue;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.returning;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.aRun;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.send;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A script runs 1 time for each execution of its node, and each request of this execution has the same result:
 * <ul>
 * <li>each page of a list, at each place of the script, also when the script gives the full URL</li>
 * <li>the repeat of a page after the status code 401</li>
 * <li>the request whose header gets a secret global variable directly before it</li>
 * </ul>
 * A script can also give the start value of a list, or the object around it. Then each next page has its own value there.
 * The send reads no placeholder in a result.
 * <p>
 * In most tests, the result has the number of the run of the script, so a second run would change a later request. A fake
 * script engine gives the outcomes, and it reads no JavaScript. The external system is a WireMock server on the loopback
 * address, and {@code /items} gives 5 array elements in pages of 2.
 */
@Timeout(60)
class NodePagingScriptTest {

	private static final String ALIAS = "getItems_1";

	private static final String NODE = "/draft/nodes/getItems_1";

	private static final Pagination BY_OFFSET = offsetIn("startAt", null);

	/** Only a page without a next value ends this list. */
	private static final Pagination BY_LINK = new Pagination("link", null, null, null, "body.$.next", "body.$.items",
			null, null);

	private static final String FIRST_PAGE = "{ \"items\": [ 1, 2 ], \"total\": 5 }";

	private static final String SECOND_PAGE = "{ \"items\": [ 3, 4 ], \"total\": 5 }";

	private static final String THIRD_PAGE = "{ \"items\": [ 5 ], \"total\": 5 }";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	/** The kept values of the connector in the run of the test. */
	private final RunKeptValues kept = aRun();

	private final FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password",
			"Password-" + UUID.randomUUID());

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystemAndTheThreads() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void resetTheExternalSystem() {
		externalSystem.resetAll();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAScript")
	void sendUsesTheResultOf1RunForEachPageWhenAPartOfTheRequestIsAScript(String place, String path, String fields,
			Function<LoggedRequest, String> reader) {
		answerThe3Pages();
		FakeRunScriptEngine engine = countingItsRuns("run");

		NodeResult result = execute(jsonOf("{url}" + path), fields.replace("SCRIPT", scriptOf("return 5;")), BY_OFFSET,
				engine);

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(List.of("0", "2", "4"), startValues());
		assertEquals(List.of("run1", "run1", "run1"), requests().stream().map(reader).toList());
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	/** Each argument: the place, the path of the URL, the other fields of the node, and the reader of the result. */
	static Stream<Arguments> placesOfAScript() {
		Function<LoggedRequest, String> path = request -> request.getUrl().split("[/?]")[2];
		Function<LoggedRequest, String> query = request -> valuesOf(request.queryParameter("note"));
		Function<LoggedRequest, String> header = request -> valuesOf(request.header("X-Note"));
		Function<LoggedRequest, String> field = request -> (String) ((Map<?, ?>) bodyOf(request)).get("note");
		Function<LoggedRequest, String> body = request -> (String) bodyOf(request);
		return Stream.of(arguments("a path parameter", "/items/:note", """
				"request": { "path": { "note": SCRIPT }, "query": { "startAt": 0 } }""", path),
				arguments("a query parameter", "/items", """
						"request": { "query": { "note": SCRIPT, "startAt": 0 } }""", query),
				arguments("a header", "/items", """
						"request": { "query": { "startAt": 0 }, "header": { "X-Note": SCRIPT } }""", header),
				arguments("a value of the body", "/items", """
						"request": { "query": { "startAt": 0 }, "body": { "note": SCRIPT } }""", field),
				arguments("the full body", "/items", """
						"request": { "query": { "startAt": 0 }, "body": SCRIPT }""", body));
	}

	/** The query of the result stays before the parameters of the node. */
	@Test
	void sendUsesTheResultOf1RunForEachPageWhenTheUrlIsAScript() {
		answerThe3Pages();
		FakeRunScriptEngine engine = countingItsRuns(systemUrl() + "/items?team=");

		NodeResult result = execute(scriptOf("return url;"), "\"request\": { \"query\": { \"startAt\": 0 } }", BY_OFFSET,
				engine);

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(List.of("POST /items?team=1&startAt=0", "POST /items?team=1&startAt=2",
				"POST /items?team=1&startAt=4"), requestsAtTheExternalSystem());
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	/** The first page gives the URL of the second one, which has the address of the result of the script. */
	@Test
	void sendUsesTheNextUrlOfThePageWhenTheUrlOfTheFirstRequestIsAScript() {
		answerInOrder(json(200, "{ \"items\": [ 1, 2 ], \"next\": " + jsonOf(systemUrl() + "/items/next") + " }"),
				json(200, "{ \"items\": [ 3 ], \"next\": null }"));
		FakeRunScriptEngine engine = countingItsRuns(systemUrl() + "/items?team=");

		NodeResult result = execute(scriptOf("return url;"), "\"request\": {}", BY_LINK, engine);

		assertEquals(List.of(1, 2, 3), itemsOf(result));
		assertEquals(List.of("POST /items?team=1", "POST /items/next"), requestsAtTheExternalSystem());
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	/** The external system ends the first token after the first page, so the second page goes out 2 times. */
	@Test
	void sendUsesTheResultOf1RunForTheRepeatWhenAPageGets401() {
		String token = "Token-" + UUID.randomUUID();
		String secondToken = "Second-" + UUID.randomUUID();
		answerTheLoginsWith(token, secondToken);
		answerInOrder(json(200, FIRST_PAGE), json(401, "{ \"error\": \"the token has ended\" }"), json(200, SECOND_PAGE),
				json(200, THIRD_PAGE));
		FakeRunScriptEngine engine = countingItsRuns("run");

		NodeResult result = execute(jsonOf("{url}/items"), """
				"request": { "query": { "startAt": 0 }, "header": { "Authorization": "Bearer {token}" },
				             "body": { "note": SCRIPT } }""".replace("SCRIPT", scriptOf("return 5;")), BY_OFFSET, engine);

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(List.of("POST /login", "POST /items?startAt=0", "POST /items?startAt=2", "POST /login",
				"POST /items?startAt=2", "POST /items?startAt=4"), requestsAtTheExternalSystem());
		List<LoggedRequest> pages = externalSystem.findAll(anyRequestedFor(urlPathMatching("/items")));
		assertAll(() -> assertEquals(List.of(Map.of("note", "run1")),
				pages.stream().map(NodePagingScriptTest::bodyOf).distinct().toList()),
				() -> assertEquals(1, engine.runs().size(), "the runs of the script"));
	}

	/** The list starts at the second page. */
	@Test
	void sendStartsAtTheResultWhenAScriptGivesTheStartValueOfTheList() {
		answerInOrder(json(200, SECOND_PAGE), json(200, THIRD_PAGE));
		FakeRunScriptEngine engine = returning("2");

		NodeResult result = execute(jsonOf("{url}/items"),
				"\"request\": { \"query\": { \"startAt\": " + scriptOf("return 2;") + " } }", BY_OFFSET, engine);

		assertEquals(List.of(3, 4, 5), itemsOf(result));
		assertEquals(List.of("2", "4"), startValues());
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	/** The object of the script has the start value, and each next page replaces only this value. */
	@Test
	void sendPutsTheNextValueIntoTheResultWhenAScriptGivesTheObjectAroundTheStartValue() {
		answerInOrder(json(200, SECOND_PAGE), json(200, THIRD_PAGE));
		FakeRunScriptEngine engine = returning("{ \"filter\": \"new\", \"paging\": { \"startAt\": 2, \"count\": 2 } }");

		NodeResult result = execute(jsonOf("{url}/items"), "\"request\": { \"body\": " + scriptOf("return page;") + " }",
				offsetIn(null, "paging.startAt"), engine);

		assertEquals(List.of(3, 4, 5), itemsOf(result));
		assertEquals(
				List.of(Map.of("filter", "new", "paging", Map.of("startAt", 2, "count", 2)),
						Map.of("filter", "new", "paging", Map.of("startAt", 4, "count", 2))),
				requests().stream().map(NodePagingScriptTest::bodyOf).toList());
		assertEquals(1, engine.runs().size(), "the runs of the script");
	}

	@Test
	void sendStartsAtTheValueOfTheInvokerWhenTheScriptOfTheStartValueReturnsNull() {
		answerThe3Pages();
		Parameter startAt = new Parameter("startAt", "query", "integer", null, null, null, null, null, BigDecimal.ZERO);
		NodeConnectorFixture connector = aConnector(BY_OFFSET)
			.withRequest(new Request("POST", "{url}/items", List.of(startAt), List.of(), null));

		NodeResult result = execute(jsonOf("{url}/items"),
				"\"request\": { \"query\": { \"startAt\": " + scriptOf("return null;") + " } }", connector,
				returning("null"));

		assertEquals(List.of(1, 2, 3, 4, 5), itemsOf(result));
		assertEquals(List.of("0", "2", "4"), startValues());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"hidden4711\"", "-1", "2.5" })
	void sendGivesIncorrectValueAndSendsNoRequestWhenTheScriptOfTheStartValueReturnsNoWholeNumber(String startValue) {
		NodeResult result = execute(jsonOf("{url}/items"),
				"\"request\": { \"query\": { \"startAt\": " + scriptOf("return start;") + " } }", BY_OFFSET,
				returning(startValue));

		assertOnlyError(NODE + "/request/query/startAt", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** The start value has no value then, but this gives no second error and no second run. */
	@Test
	void sendGivesOnlyTheErrorOfTheScriptAfter1RunWhenTheScriptOfTheStartValueStopsWithAnError() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed("TypeError", 1));

		NodeResult result = execute(jsonOf("{url}/items"),
				"\"request\": { \"query\": { \"startAt\": " + scriptOf("return start;") + " } }", BY_OFFSET, engine);

		assertOnlyError(NODE + "/request/query/startAt/$oc_script", NodeErrorCode.SCRIPT_FAILED, result);
		assertEquals(1, engine.runs().size(), "the runs of the script");
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** The external system could read this value for each page, and the list would repeat its elements. */
	@Test
	void sendGivesIncorrectValueAtTheUrlAndSendsNoRequestWhenTheQueryOfTheResultHasTheStartValue() {
		NodeResult result = execute(scriptOf("return url;"), "\"request\": { \"query\": { \"startAt\": 0 } }", BY_OFFSET,
				returning(jsonOf(systemUrl() + "/items?startAt=0")));

		assertOnlyError(NODE + "/url", NodeErrorCode.INCORRECT_VALUE, result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** The connector has an item {@code token}, which needs a login. No part of the node needs it. */
	@Test
	void sendSendsTheTextOfTheResultWithoutALoginWhenItHasTheFormOfAPlaceholder() {
		answerInOrder(json(200, THIRD_PAGE));

		NodeResult result = execute(jsonOf("{url}/items"), """
				"request": { "query": { "note": SCRIPT }, "header": { "X-Note": SCRIPT }, "body": { "note": SCRIPT } }"""
			.replace("SCRIPT", scriptOf("return 5;")), aConnector(null), returning("\"{token}\""));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of("POST /items?note=%7Btoken%7D"), requestsAtTheExternalSystem());
		LoggedRequest request = requests().getFirst();
		assertAll(() -> assertEquals("{token}", valuesOf(request.header("X-Note"))),
				() -> assertEquals(Map.of("note", "{token}"), bodyOf(request)));
	}

	@Test
	void sendSendsTheTextOfTheUrlWithoutALoginWhenTheResultHasTheFormOfAPlaceholder() {
		answerInOrder(json(200, THIRD_PAGE));

		NodeResult result = execute(scriptOf("return url;"), "\"request\": {}", aConnector(null),
				returning(jsonOf(systemUrl() + "/items/{token}")));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of("POST /items/%7Btoken%7D"), requestsAtTheExternalSystem());
	}

	/** The header gets the secret only at the send, after the run of the 2 scripts. */
	@Test
	void sendSendsTheSecretAndTheResultsOf1RunWhenAHeaderHasASecretGlobalVariable() {
		String token = "Token-" + UUID.randomUUID();
		externalSystem.stubFor(post(anyUrl()).withHeader("Authorization", equalTo("Bearer " + token))
			.willReturn(json(200, "{}")));
		FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(code -> new ScriptOutcome.Returned(
				jsonOf(code.equals("return url;") ? systemUrl() + "/messages" : "Printer")));
		NodeInput node = node(ALIAS, """
				{ "type": "request", "method": "POST", "url": URL,
				  "request": { "header": { "Authorization": "Bearer {#global.token}" }, "body": { "title": TITLE } } }"""
			.replace("URL", scriptOf("return url;"))
			.replace("TITLE", scriptOf("return title;")));

		NodeResult result = send(action, preparedOperation(action, withSecretVariable(node, "token", systemUrl())),
				List.of(), new FakeRunValues().withSecret("{#global.token}", token), engine, null, secrets);

		assertEquals(200, assertInstanceOf(NodeResult.Done.class, result).response().statusCode());
		assertEquals(List.of("POST /messages"), requestsAtTheExternalSystem());
		assertAll(() -> assertEquals(Map.of("title", "Printer"), bodyOf(requests().getFirst())),
				() -> assertEquals(2, engine.runs().size(), "the runs of the 2 scripts"));
	}

	/** Executes a node in a run without a value, 1 time. The preparation of the node finds no error. */
	private NodeResult execute(String url, String fields, Pagination pagination, FakeRunScriptEngine engine) {
		return execute(url, fields, aConnector(pagination), engine);
	}

	/**
	 * @param url    the URL of the node as JSON
	 * @param fields the other fields of the node, as JSON
	 */
	private NodeResult execute(String url, String fields, NodeConnectorFixture connector, FakeRunScriptEngine engine) {
		String json = "{ \"type\": \"operation\", \"connector\": \"tickets\", \"operation\": \"getPrivate\", "
				+ "\"method\": \"POST\", \"url\": " + url + ", " + fields + " }";
		return send(action, preparedOperation(action, node(ALIAS, json, connector.build())), List.of(),
				new FakeRunValues(), engine, kept, secrets);
	}

	/** @return a script engine whose results are texts: the start of the text, and then the number of the run from 1 */
	private static FakeRunScriptEngine countingItsRuns(String start) {
		AtomicInteger runs = new AtomicInteger();
		return FakeRunScriptEngine.thatRuns(_ -> new ScriptOutcome.Returned(jsonOf(start + runs.incrementAndGet())));
	}

	/** @param pagination the pagination of the operation; {@code null} for an operation without one */
	private static NodeConnectorFixture aConnector(Pagination pagination) {
		return NodeConnectorFixture.aConnector(systemUrl()).withPagination(pagination);
	}

	/** @return the pagination by offset with 1 of the 2 targets */
	private static Pagination offsetIn(String param, String field) {
		return new Pagination("offset", param, null, field, null, "body.$.items", "body.$.total", null);
	}

	private static void answerThe3Pages() {
		answerInOrder(json(200, FIRST_PAGE), json(200, SECOND_PAGE), json(200, THIRD_PAGE));
	}

	/** Each next request to {@code /items} or below it gets the next response, whatever the request has. */
	private static void answerInOrder(ResponseDefinitionBuilder... responses) {
		String before = Scenario.STARTED;
		for (int i = 0; i < responses.length; i++) {
			String after = "after the response " + i;
			externalSystem.stubFor(any(urlPathMatching("/items(/.*)?")).inScenario("pages")
				.whenScenarioStateIs(before)
				.willSetStateTo(after)
				.willReturn(responses[i]));
			before = after;
		}
	}

	/** Each login gives the next token. */
	private static void answerTheLoginsWith(String... tokens) {
		String before = Scenario.STARTED;
		for (String next : tokens) {
			externalSystem.stubFor(post("/login").inScenario("login")
				.whenScenarioStateIs(before)
				.willSetStateTo(next)
				.willReturn(json(200, "{ \"token\": " + jsonOf(next) + " }")));
			before = next;
		}
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	private static List<?> itemsOf(NodeResult result) {
		String body = assertInstanceOf(NodeResult.Done.class, result).response().body();
		return (List<?>) ((Map<?, ?>) valueOf(body)).get("items");
	}

	/** @return the method, the path and the query of each request, in the order of arrival */
	private static List<String> requestsAtTheExternalSystem() {
		return requests().stream().map(request -> request.getMethod() + " " + request.getUrl()).toList();
	}

	private static List<LoggedRequest> requests() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()));
	}

	/** @return the query parameter {@code startAt} of each request, in the order of arrival */
	private static List<String> startValues() {
		return requests().stream().map(request -> valuesOf(request.queryParameter("startAt"))).toList();
	}

	/** @return the values with a comma between them, so a value that a request has 2 times is visible */
	private static String valuesOf(MultiValue values) {
		return values.isPresent() ? String.join(",", values.values()) : "no value";
	}

	private static Object bodyOf(LoggedRequest request) {
		return valueOf(new String(request.getBody(), StandardCharsets.UTF_8));
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
