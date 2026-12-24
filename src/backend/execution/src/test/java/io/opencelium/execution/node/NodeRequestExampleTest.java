package io.opencelium.execution.node;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A small workflow to try nodes by hand. Each test executes nodes of {@link #NODES} in their order. It prints each
 * request that the external system gets, and the result of each node. The result of an incorrect node is its errors, and
 * the external system gets no request. To see another result, change the nodes, and run
 * {@code ./gradlew :execution:test --tests "*NodeRequestExampleTest" --info}.
 * <p>
 * In a URL, {@code SYSTEM} is the external system, {@code OTHER} is the same server with another host name, and
 * {@code CLOSED} is a port without a server. The node of an operation has the connector of
 * {@link io.opencelium.execution.testsupport.fixture.NodeConnectorFixture}, whose authentication step {@code login} gives
 * the item {@code token}. It names an operation of {@link #OPERATIONS}. The password and the tokens are random values of
 * the test. The nodes of 1 run share the token for the lifetime of the item. The external system gives these answers:
 * <ul>
 * <li>{@code POST /tickets}: the status code 201 and a JSON body with an {@code id}</li>
 * <li>{@code GET /missing}: the status code 404 and a JSON body</li>
 * <li>{@code GET /tickets/<id>}: the status code 200 and a JSON body with an {@code id}</li>
 * <li>{@code POST /login}: the status code 200 and a JSON body with a new {@code token}</li>
 * <li>{@code GET /private}: the status code 200 and a JSON body for the last token, and else the status code 401</li>
 * </ul>
 */
class NodeRequestExampleTest {

	/** The JSON of each node, by its alias. */
	private static final Map<String, String> NODES = new LinkedHashMap<>();

	static {
		NODES.put("createTicket_1", """
				{
				  "type": "request", "method": "POST", "url": "SYSTEM/tickets",
				  "request": {
				    "header": { "X-Team": "Team blue" },
				    "body": { "subject": "Router 7 in A 7", "priority": 3 }
				  }
				}""");
		NODES.put("getMissing_1", """
				{ "type": "request", "method": "GET", "url": "SYSTEM/missing" }""");
		NODES.put("getClosed_1", """
				{ "type": "request", "method": "GET", "url": "CLOSED/tickets" }""");
		NODES.put("createTicketWithAForm_1", """
				{
				  "type": "request", "method": "POST", "url": "SYSTEM/tickets",
				  "contentType": "application/x-www-form-urlencoded",
				  "request": { "body": { "subject": "Router 7", "tags": [ "blue", "new" ] } }
				}""");
		NODES.put("getTicket_1", """
				{
				  "type": "request", "method": "GET", "url": "SYSTEM/tickets/:ticketId",
				  "request": { "path": { "ticketId": "a/b" }, "query": { "state": "new" } }
				}""");
		NODES.put("updateTicketWithErrors_1", """
				{
				  "type": "request", "method": "PUT", "url": "SYSTEM/tickets/:ticketId",
				  "request": {
				    "path": { "ticketId": "" },
				    "header": { "X-Team": "Team blue\\r\\nX-Admin: 1" },
				    "body": { "subject": "Router 7" }
				  }
				}""");
		NODES.put("createTicketWithXml_1", """
				{
				  "type": "request", "method": "POST", "url": "SYSTEM/tickets", "contentType": "application/xml",
				  "request": { "body": { "subject": "Router 7" } }
				}""");
		NODES.put("getPrivate_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getPrivate",
				  "method": "GET", "url": "{url}/private",
				  "request": { "header": { "Authorization": "Bearer {token}" } }
				}""");
		NODES.put("getPrivate_2", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getPrivate",
				  "method": "GET", "url": "{url}/private",
				  "request": { "header": { "Authorization": "Bearer {token}" } }
				}""");
		NODES.put("getPrivateFromAnotherHost_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getPrivate",
				  "method": "GET", "url": "OTHER/private",
				  "request": { "header": { "Authorization": "Bearer {token}" } }
				}""");
		NODES.put("getPrivateWithAnErrorCondition_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getPrivateWithoutAWarning",
				  "method": "GET", "url": "{url}/private",
				  "request": { "header": { "Authorization": "Bearer {token}" } }
				}""");
	}

	/** The error conditions for the status code 200 of each operation of the invoker, by the name of the operation. */
	private static final Map<String, ErrorCondition[]> OPERATIONS = Map.of("getPrivate", new ErrorCondition[0],
			"getPrivateWithoutAWarning", new ErrorCondition[] { exists("body.$.warning") });

	/** The result of a node {@code GET /private} with the last token. */
	private static final String DONE = "done 200 { \"id\": 4711, \"warning\": \"old version\" }";

	private static final String PASSWORD = "Password-" + UUID.randomUUID();

	/** The tokens that the external system gives in 1 test, in the order of the logins. */
	private static final List<String> TOKENS = List.of("Token1-" + UUID.randomUUID(), "Token2-" + UUID.randomUUID(),
			"Token3-" + UUID.randomUUID());

	/** The state of the external system: the last token that it gave. */
	private static final String LAST_TOKEN = "the last token";

	/** The lifetime of the item {@code token} in seconds, for the nodes of 1 run. */
	private static final int LIFETIME = 3600;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private static String closedSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@BeforeAll
	static void startTheExternalSystem() throws IOException {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
		externalSystem.stubFor(post("/tickets").willReturn(aResponse().withStatus(201)
			.withHeader("Content-Type", "application/json")
			.withBody("{ \"id\": 4711 }")));
		externalSystem.stubFor(get("/missing").willReturn(aResponse().withStatus(404)
			.withHeader("Content-Type", "application/json")
			.withBody("{ \"error\": \"no such page\" }")));
		externalSystem.stubFor(get(urlPathMatching("/tickets/.+")).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{ \"id\": 4711 }")));
		externalSystem.stubFor(get("/private").willReturn(aResponse().withStatus(401)));
		String before = Scenario.STARTED;
		for (String token : TOKENS) {
			externalSystem.stubFor(post("/login").inScenario(LAST_TOKEN)
				.whenScenarioStateIs(before)
				.willSetStateTo(token)
				.willReturn(aResponse().withStatus(200)
					.withHeader("Content-Type", "application/json")
					.withBody("{ \"token\": \"" + token + "\" }")));
			externalSystem.stubFor(get("/private").withHeader("Authorization", equalTo("Bearer " + token))
				.inScenario(LAST_TOKEN)
				.whenScenarioStateIs(token)
				.willReturn(aResponse().withStatus(200)
					.withHeader("Content-Type", "application/json")
					.withBody("{ \"id\": 4711, \"warning\": \"old version\" }")));
			before = token;
		}
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
			closedSystem = "http://127.0.0.1:" + socket.getLocalPort();
		}
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheLastToken() {
		externalSystem.resetScenarios();
	}

	@Test
	void sendGivesTheResultOfEachNodeWhenTheWorkflowHasNoProxy() {
		Map<String, String> results = new LinkedHashMap<>();
		for (String alias : List.of("createTicket_1", "getMissing_1", "getClosed_1")) {
			results.put(alias, execute(alias, Optional.empty()));
		}

		assertAll(() -> assertEquals("done 201 { \"id\": 4711 }", results.get("createTicket_1")),
				() -> assertTrue(
						results.get("getMissing_1").startsWith("status-code 404 { \"error\": \"no such page\" }")),
				() -> assertTrue(results.get("getClosed_1").startsWith("no-connection")),
				() -> assertFalse(results.toString().contains("Router 7"), "the request body in a result"));
	}

	@Test
	void sendGivesTheProxyTheRequestWhenTheWorkflowHasAGlobalProxy() {
		try (TestProxy proxy = new TestProxy()) {
			String result = execute("createTicket_1", Optional
				.of(new RequestProxy(new ProxyAddress("127.0.0.1", proxy.port()), null, null, List.of())));
			proxy.requests().forEach(request -> System.out.println("  the proxy got: " + request));

			assertEquals("done 201 { \"id\": 4711 }", result);
			assertEquals(List.of(new ProxyRequest("POST", systemUrl() + "/tickets", null)), proxy.requests());
		}
	}

	@Test
	void sendGivesTheExternalSystem1FieldForEachElementWhenAFormHasAList() {
		String result = execute("createTicketWithAForm_1", Optional.empty());

		assertEquals("done 201 { \"id\": 4711 }", result);
		externalSystem.verify(1, postRequestedFor(urlEqualTo("/tickets"))
			.withRequestBody(equalTo("subject=Router+7&tags=blue&tags=new")));
	}

	@Test
	void sendGivesTheExternalSystemAnEncodedSlashWhenAPathParameterHasASlash() {
		String result = execute("getTicket_1", Optional.empty());

		assertEquals("done 200 { \"id\": 4711 }", result);
		externalSystem.verify(1, getRequestedFor(urlEqualTo("/tickets/a%2Fb?state=new")));
	}

	@Test
	void prepareGives2ErrorsAndNoRequestWhenANodeHas2IncorrectFields() {
		List<String> lines = execute("updateTicketWithErrors_1", Optional.empty()).lines().map(String::strip).toList();

		assertAll(() -> assertEquals(3, lines.size(), "the first line and 1 line for each error"),
				() -> assertEquals("incorrect", lines.getFirst()),
				() -> assertTrue(lines.get(1).startsWith(
						"/draft/nodes/updateTicketWithErrors_1/request/path/ticketId incorrect-value: ")),
				() -> assertTrue(lines.get(2).startsWith(
						"/draft/nodes/updateTicketWithErrors_1/request/header/X-Team incorrect-value: ")),
				() -> externalSystem.verify(0, anyRequestedFor(anyUrl())));
	}

	@Test
	void prepareGivesUnknownFormatAndNoRequestWhenTheMediaTypeIsXml() {
		List<String> lines = execute("createTicketWithXml_1", Optional.empty()).lines().map(String::strip).toList();

		assertAll(() -> assertEquals(2, lines.size(), "the first line and 1 line for the error"),
				() -> assertTrue(
						lines.get(1).startsWith("/draft/nodes/createTicketWithXml_1/contentType unknown-format: ")),
				() -> externalSystem.verify(0, anyRequestedFor(anyUrl())));
	}

	@Test
	void sendGivesTheExternalSystemTheLoginAndThenTheTokenWhenTheConnectorHasAnAuthenticationStep() {
		String result = execute("getPrivate_1", Optional.empty());

		assertEquals("done 200 { \"id\": 4711, \"warning\": \"old version\" }", result);
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
	}

	@Test
	void prepareGivesNewAddressAndNoRequestWhenAnOperationNodeHasAnotherHost() {
		List<String> lines = execute("getPrivateFromAnotherHost_1", Optional.empty()).lines().map(String::strip).toList();

		assertAll(() -> assertEquals(2, lines.size(), "the first line and 1 line for the error"),
				() -> assertTrue(
						lines.get(1).startsWith("/draft/nodes/getPrivateFromAnotherHost_1/url new-address: ")),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	@Test
	void sendGivesErrorConditionAndTheResponseWhenAnErrorConditionOfTheOperationApplies() {
		String result = execute("getPrivateWithAnErrorCondition_1", Optional.empty());

		assertTrue(result.startsWith("error-condition 200 { \"id\": 4711, \"warning\": \"old version\" }: "), result);
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
	}

	@Test
	void sendSends1LoginWhen2NodesOfARunNeedTheToken() {
		RunKeptValues run = aRun();

		assertEquals(DONE, execute("getPrivate_1", withALifetime(), run));
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(DONE, execute("getPrivate_2", withALifetime(), run));
		assertEquals(List.of("GET /private"), requestsAtTheExternalSystem());
	}

	@Test
	void sendSends1LoginWhen2NodesOfARunNeedTheTokenAtTheSameTime() throws Exception {
		RunKeptValues run = aRun();
		CyclicBarrier start = new CyclicBarrier(2);
		externalSystem.resetRequests();

		List<RunningCall<String>> nodes = Stream.of("getPrivate_1", "getPrivate_2")
			.map(alias -> RunningCall.start(() -> {
				start.await(10, TimeUnit.SECONDS);
				return resultOf(alias, withALifetime(), run);
			}))
			.toList();
		String first = nodes.getFirst().result();
		String second = nodes.getLast().result();
		print("getPrivate_1 at the same time as getPrivate_2", first);
		System.out.println("  the result of getPrivate_2: " + second);

		assertEquals(List.of(DONE, DONE), List.of(first, second));
		assertEquals(List.of("POST /login", "GET /private", "GET /private"), requestsAtTheExternalSystem());
	}

	/** Another program sends a login between the 2 nodes, so the external system refuses the first token. */
	@Test
	void sendSendsASecondLoginAndRepeatsTheRequestWhenTheExternalSystemRefusesTheFirstToken() {
		RunKeptValues run = aRun();
		assertEquals(DONE, execute("getPrivate_1", withALifetime(), run));
		externalSystem.setScenarioState(LAST_TOKEN, TOKENS.get(1));

		String second = execute("getPrivate_2", withALifetime(), run);

		assertEquals(DONE, second);
		assertEquals(List.of("GET /private", "POST /login", "GET /private"), requestsAtTheExternalSystem());
	}

	@Test
	void sendSendsALoginForEachNodeOfARunWhenTheItemHasNoLifetime() {
		RunKeptValues run = aRun();

		assertEquals(DONE, execute("getPrivate_1", aConnector(systemUrl()), run));
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
		assertEquals(DONE, execute("getPrivate_2", aConnector(systemUrl()), run));
		assertEquals(List.of("POST /login", "GET /private"), requestsAtTheExternalSystem());
	}

	/** @return the kept values of the connector in a new run */
	private static RunKeptValues aRun() {
		return new RunKeptValues(InstantSource.system());
	}

	/** The connector with the operation {@code getPrivate}. A run keeps the value of its item {@code token}. */
	private static NodeConnectorFixture withALifetime() {
		return aConnector(systemUrl()).withLifetime("token", LIFETIME);
	}

	/** Executes the node of the run 1 time, and prints the requests of this execution and the result. */
	private String execute(String alias, NodeConnectorFixture connector, RunKeptValues run) {
		externalSystem.resetRequests();
		String result = resultOf(alias, connector, run);
		print(alias, result);
		return result;
	}

	private String resultOf(String alias, NodeConnectorFixture connector, RunKeptValues run) {
		return resultOf(node(alias, jsonOf(alias), connector.build()), prepared -> action.send(prepared, List.of(), run,
				FakeNodeSecrets.withProtectedValue("password", PASSWORD)));
	}

	/** Executes the node 1 time, and prints the requests of this execution and the result. */
	private String execute(String alias, Optional<RequestProxy> proxy) {
		externalSystem.resetRequests();
		FakeNodeSecrets secrets = new FakeNodeSecrets(Map.of("password", PASSWORD), () -> proxy);
		String result = resultOf(inputOf(alias, jsonOf(alias)), prepared -> action.send(prepared, List.of(), secrets));
		print(alias, result);
		return result;
	}

	private String resultOf(NodeInput node, Function<PreparedNode, NodeResult> send) {
		return textOf(switch (action.prepare(node)) {
			case PreparedNode prepared -> send.apply(prepared);
			case IncorrectNode incorrect -> incorrect;
		});
	}

	/** @return the JSON of the node, with the URL of each system */
	private static String jsonOf(String alias) {
		return NODES.get(alias)
			.replace("SYSTEM", systemUrl())
			.replace("OTHER", "http://localhost:" + externalSystem.port())
			.replace("CLOSED", closedSystem);
	}

	/** Prints the title, each request since the last reset, and the result. */
	private static void print(String title, String result) {
		System.out.println(title);
		externalSystem.findAll(anyRequestedFor(anyUrl())).forEach(NodeRequestExampleTest::print);
		System.out.println("  the result: " + result);
	}

	/** @return the node, with its connector when it names an operation */
	private static NodeInput inputOf(String alias, String json) {
		Object operation = ((Map<?, ?>) JsonFixture.valueOf(json)).get("operation");
		return operation == null ? node(alias, json)
				: node(alias, json,
						aConnector(systemUrl()).withResponses(response("200", OPERATIONS.get(operation))).build());
	}

	/** @return the method and the path of each request of the last execution, in the order of arrival */
	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()))
			.stream()
			.map(request -> request.getMethod() + " " + request.getUrl())
			.toList();
	}

	private static void print(LoggedRequest request) {
		System.out.println("  the external system got: " + request.getMethod() + " " + request.getUrl());
		request.getHeaders().all().forEach(
				header -> System.out.println("    " + header.key() + ": " + String.join(", ", header.values())));
		System.out.println("    " + new String(request.getBody(), StandardCharsets.UTF_8));
	}

	/** For example {@code status-code 404}, then the response body and the message. Each error of a node has a line. */
	private static String textOf(NodeResult result) {
		return switch (result) {
			case NodeResult.Done done -> "done " + done.response().statusCode() + " " + done.response().body();
			case NodeResult.FailedRequest failed -> nameOf(failed.code()) + " " + failed.statusCode() + " "
					+ (failed.response() == null ? "without a response" : failed.response().body()) + ": "
					+ failed.message();
			case IncorrectNode incorrect -> "incorrect" + incorrect.errors().stream()
				.map(error -> "\n    " + error.path() + " " + nameOf(error.code()) + ": " + error.message())
				.collect(Collectors.joining());
		};
	}

	/** For example {@code status-code}. */
	private static String nameOf(Enum<?> constant) {
		return constant.name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
