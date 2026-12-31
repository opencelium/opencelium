package io.opencelium.execution.node;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RequestFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.DEFAULT_MAX_PAGES;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.aRun;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.send;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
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
 * the test. The nodes of 1 run share the token for the lifetime of the item.
 * <p>
 * A node with a reference, for example <code>{#createTicket_1.rs.body.$.id}</code>, needs the result of an earlier node.
 * Its test executes the 2 nodes in 1 run, and the second node gets the values from the execution data of this run.
 * <p>
 * The run has the secret global variable {@code token}, whose only address is {@code SYSTEM}. Its value is a random value
 * of the test. The test prints it only as a part of a request that the external system gets. An error or a result with
 * this value is a mistake of the engine.
 * <p>
 * The external system gives these answers:
 * <ul>
 * <li>{@code POST /tickets}: the status code 201 and a JSON body with an {@code id}</li>
 * <li>{@code GET /missing}: the status code 404 and a JSON body</li>
 * <li>{@code GET /texts}: the status code 200 and a JSON body with an empty text, a text with the form of a placeholder,
 * and the {@code host} with the other host name and the port of the external system</li>
 * <li>{@code GET /tickets/<id>}: the status code 200 and a JSON body with an {@code id}</li>
 * <li>{@code POST /login}: the status code 200 and a JSON body with a new {@code token}</li>
 * <li>{@code GET /private}: the status code 200 and a JSON body for the last token, and else the status code 401</li>
 * <li>{@code GET /items?startAt=<number>}: the status code 200 and 1 page of a list with 5 array elements, for the
 * numbers 0, 2 and 4; the token is not necessary</li>
 * <li>the other URLs of {@link #PAGES_BY_URL}: the status code 200 and 1 page, which names the next page</li>
 * <li>{@code GET /open-items?cursor=c4}: the status code 204 without a body</li>
 * <li>{@code GET /moved-items}: the status code 200 and 1 page, whose next URL is at the port without a server</li>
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
		NODES.put("getItems_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getItems",
				  "method": "GET", "url": "{url}/items",
				  "request": { "query": { "startAt": 0, "maxResults": 2 } }
				}""");
		NODES.put("getItemsWithTheToken_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getItems",
				  "method": "GET", "url": "{url}/items",
				  "request": {
				    "query": { "startAt": 0, "maxResults": 2 }, "header": { "Authorization": "Bearer {token}" }
				  }
				}""");
		NODES.put("getItemsByCursor_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getItemsByCursor",
				  "method": "GET", "url": "{url}/cursor-items"
				}""");
		NODES.put("getItemsByLink_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getItemsByLink",
				  "method": "GET", "url": "{url}/linked-items"
				}""");
		NODES.put("getItemsWithTheSameCursor_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getItemsByCursor",
				  "method": "GET", "url": "{url}/repeated-items"
				}""");
		NODES.put("getItemsFromAnotherPort_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getItemsByLink",
				  "method": "GET", "url": "{url}/moved-items"
				}""");
		NODES.put("getItemsWithoutATotal_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getItemsByCursor",
				  "method": "GET", "url": "{url}/open-items"
				}""");
		NODES.put("getTexts_1", """
				{ "type": "request", "method": "GET", "url": "SYSTEM/texts" }""");
		NODES.put("copyTicket_1", """
				{
				  "type": "request", "method": "POST", "url": "SYSTEM/tickets",
				  "request": {
				    "header": { "X-Original": "Ticket {#createTicket_1.rs.body.$.id}" },
				    "body": {
				      "original": "{#createTicket_1.rs.body.$.id}",
				      "subject": "Copy of {#createTicket_1.rq.body.$.subject}",
				      "urgent": { "$oc_expr": "{#createTicket_1.rq.body.$.priority} < 3" }
				    }
				  }
				}""");
		NODES.put("updateTicketWithoutValues_1", """
				{
				  "type": "request", "method": "PUT", "url": "SYSTEM/tickets/:ticketId",
				  "request": {
				    "path": { "ticketId": "{#getTexts_1.rs.body.$.empty}" },
				    "body": { "CI": "{#getTexts_1.rs.body.$.id}" }
				  }
				}""");
		NODES.put("createTicketWithAPlaceholderText_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getPrivate",
				  "method": "POST", "url": "{url}/tickets",
				  "request": {
				    "header": { "Authorization": "Bearer {token}" },
				    "body": { "text": "{#getTexts_1.rs.body.$.placeholder}" }
				  }
				}""");
		NODES.put("getPrivateFromTheHostOfAResponse_1", """
				{
				  "type": "operation", "connector": "tickets", "operation": "getPrivate",
				  "method": "GET", "url": "http://{#getTexts_1.rs.body.$.host}/private",
				  "request": { "header": { "Authorization": "Bearer {token}" } }
				}""");
		NODES.put("createTicketWithASecret_1", """
				{
				  "type": "request", "method": "POST", "url": "SYSTEM/tickets",
				  "request": {
				    "header": { "Authorization": { "$oc_expr": "concat('Bearer ', {#global.token})" } },
				    "body": { "subject": "Router 7" }
				  }
				}""");
		NODES.put("createTicketWithASecretInTheBody_1", """
				{
				  "type": "request", "method": "POST", "url": "SYSTEM/tickets",
				  "request": { "body": { "subject": "Router 7", "key": "{#global.token}" } }
				}""");
		NODES.put("createTicketWithASecretAtTheHostOfAResponse_1", """
				{
				  "type": "request", "method": "POST", "url": "http://{#getTexts_1.rs.body.$.host}/tickets",
				  "request": {
				    "header": { "Authorization": { "$oc_expr": "concat('Bearer ', {#global.token})" } },
				    "body": { "subject": "Router 7" }
				  }
				}""");
		NODES.put("copyTheHeaders_1", """
				{
				  "type": "request", "method": "POST", "url": "SYSTEM/tickets",
				  "request": {
				    "header": { "X-Copy": "{#createTicketWithASecret_1.rq.header.$.Authorization}" },
				    "body": { "subject": "{#createTicketWithASecret_1.rq.body.$.subject}" }
				  }
				}""");
	}

	/** The error conditions for the status code 200 of each operation of the invoker, by the name of the operation. */
	private static final Map<String, ErrorCondition[]> OPERATIONS = Map.of("getPrivate", new ErrorCondition[0],
			"getPrivateWithoutAWarning", new ErrorCondition[] { exists("body.$.warning") }, "getItems",
			new ErrorCondition[0], "getItemsByCursor", new ErrorCondition[0], "getItemsByLink", new ErrorCondition[0]);

	/** The pagination of each operation of the invoker that gives a list in pages, by the name of the operation. */
	private static final Map<String, Pagination> PAGINATIONS = Map.of("getItems",
			new Pagination("offset", "startAt", null, null, null, "body.$.items", "body.$.total", null),
			"getItemsByCursor",
			new Pagination("cursor", "cursor", null, null, "body.$.next", "body.$.items", "body.$.total", null),
			"getItemsByLink",
			new Pagination("link", null, null, null, "body.$.next", "body.$.items", "body.$.total", null));

	/** The body of each page of the list, by its start value. */
	private static final Map<String, String> PAGES = Map.of(
			"0", "{ \"items\": [ { \"id\": 1 }, { \"id\": 2 } ], \"total\": 5 }",
			"2", "{ \"items\": [ { \"id\": 3 }, { \"id\": 4 } ], \"total\": 5 }",
			"4", "{ \"items\": [ { \"id\": 5 } ], \"total\": 5 }");

	/** The body of each page that names its next page, by the path and the query of its URL. */
	private static final Map<String, String> PAGES_BY_URL = Map.ofEntries(
			Map.entry("/cursor-items",
					"{ \"items\": [ { \"id\": 1 }, { \"id\": 2 } ], \"total\": 5, \"next\": \"c2\" }"),
			Map.entry("/cursor-items?cursor=c2",
					"{ \"items\": [ { \"id\": 3 }, { \"id\": 4 } ], \"total\": 5, \"next\": \"c3\" }"),
			Map.entry("/cursor-items?cursor=c3", "{ \"items\": [ { \"id\": 5 } ], \"total\": 5, \"next\": \"c4\" }"),
			Map.entry("/linked-items",
					"{ \"items\": [ { \"id\": 1 }, { \"id\": 2 } ], \"total\": 5, \"next\": \"/linked-items?page=2\" }"),
			Map.entry("/linked-items?page=2",
					"{ \"items\": [ { \"id\": 3 }, { \"id\": 4 } ], \"total\": 5, \"next\": \"?page=3\" }"),
			Map.entry("/linked-items?page=3",
					"{ \"items\": [ { \"id\": 5 } ], \"total\": 5, \"next\": \"?page=4\" }"),
			Map.entry("/repeated-items", "{ \"items\": [ { \"id\": 1 } ], \"next\": \"c2\" }"),
			Map.entry("/repeated-items?cursor=c2", "{ \"items\": [ { \"id\": 2 } ], \"next\": \"c2\" }"),
			Map.entry("/open-items", "{ \"items\": [ { \"id\": 1 }, { \"id\": 2 } ], \"next\": \"c2\" }"),
			Map.entry("/open-items?cursor=c2", "{ \"items\": [ { \"id\": 3 }, { \"id\": 4 } ], \"next\": \"c3\" }"),
			Map.entry("/open-items?cursor=c3", "{ \"items\": [ { \"id\": 5 } ], \"next\": \"c4\" }"));

	/** The result of a node {@code GET /private} with the last token. */
	private static final String DONE = "done 200 { \"id\": 4711, \"warning\": \"old version\" }";

	private static final String PASSWORD = "Password-" + UUID.randomUUID();

	/** The name of the secret global variable of each run. */
	private static final String SECRET_VARIABLE = "token";

	/** The value of the secret global variable. */
	private static final String SECRET = "Secret-" + UUID.randomUUID();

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

	/** The number of times that the run of {@link #executeRun} gave the value of the secret global variable. */
	private final AtomicInteger secretReads = new AtomicInteger();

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
		externalSystem.stubFor(get("/texts").willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{ \"empty\": \"\", \"placeholder\": \"{token}\", \"host\": \"" + otherHost() + "\" }")));
		externalSystem.stubFor(get(urlPathMatching("/tickets/.+")).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{ \"id\": 4711 }")));
		PAGES.forEach((start, body) -> externalSystem
			.stubFor(get(urlPathEqualTo("/items")).withQueryParam("startAt", equalTo(start))
				.willReturn(aResponse().withStatus(200)
					.withHeader("Content-Type", "application/json")
					.withBody(body))));
		PAGES_BY_URL.forEach((url, body) -> externalSystem.stubFor(get(url).willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody(body))));
		externalSystem.stubFor(get("/open-items?cursor=c4").willReturn(aResponse().withStatus(204)));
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
		externalSystem.stubFor(get("/moved-items").willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{ \"items\": [ { \"id\": 1 } ], \"next\": \"" + closedSystem + "/items?page=2\" }")));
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

	@Test
	void sendGives1ResponseWithAllElementsWhenTheOperationGivesItsListInPages() {
		String result = execute("getItems_1", Optional.empty());

		assertAllItems(result);
		assertEquals(List.of("GET /items?startAt=0&maxResults=2", "GET /items?startAt=2&maxResults=2",
				"GET /items?startAt=4&maxResults=2"), requestsAtTheExternalSystem());
	}

	/** The list has 3 pages. */
	@Test
	void sendGivesTooManyPagesAfter2RequestsWhenTheLimitOfThePagesIs2() {
		String result = execute(inputOf("getItems_1", 2), Optional.empty());

		assertTrue(result.startsWith("too-many-pages 200 " + PAGES.get("2") + ": "), result);
		assertEquals(List.of("GET /items?startAt=0&maxResults=2", "GET /items?startAt=2&maxResults=2"),
				requestsAtTheExternalSystem());
	}

	@Test
	void sendSends1LoginForAllPagesWhenTheConnectorHasAnAuthenticationStep() {
		String result = execute("getItemsWithTheToken_1", Optional.empty());

		assertAllItems(result);
		assertEquals(List.of("POST /login", "GET /items?startAt=0&maxResults=2", "GET /items?startAt=2&maxResults=2",
				"GET /items?startAt=4&maxResults=2"), requestsAtTheExternalSystem());
	}

	@Test
	void sendGives1ResponseWithAllElementsWhenEachPageGivesTheNextCursor() {
		String result = execute("getItemsByCursor_1", Optional.empty());

		assertIdsOf5Items("done 200 ", result);
		assertEquals(List.of("GET /cursor-items", "GET /cursor-items?cursor=c2", "GET /cursor-items?cursor=c3"),
				requestsAtTheExternalSystem());
	}

	@Test
	void sendGives1ResponseWithAllElementsWhenEachPageGivesTheNextUrlAsARelativeUrl() {
		String result = execute("getItemsByLink_1", Optional.empty());

		assertIdsOf5Items("done 200 ", result);
		assertEquals(List.of("GET /linked-items", "GET /linked-items?page=2", "GET /linked-items?page=3"),
				requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesRepeatedPageAfter2RequestsWhenTheExternalSystemGivesTheSameCursor2Times() {
		String result = execute("getItemsWithTheSameCursor_1", Optional.empty());

		assertTrue(result.startsWith("repeated-page 200 { \"items\": [ { \"id\": 2 } ], \"next\": \"c2\" }: "), result);
		assertEquals(List.of("GET /repeated-items", "GET /repeated-items?cursor=c2"), requestsAtTheExternalSystem());
	}

	/** A request to the other port would give {@code no-connection}. */
	@Test
	void sendGivesNextAddressWhenTheNextUrlNamesAnotherPort() {
		String result = execute("getItemsFromAnotherPort_1", Optional.empty());

		assertTrue(result.startsWith("next-address 200 { \"items\": [ { \"id\": 1 } ], \"next\": "), result);
		assertEquals(List.of("GET /moved-items"), requestsAtTheExternalSystem());
	}

	/** Each page gives a next cursor, so the engine finds the end of the list only with the status code 204. */
	@Test
	void sendGives1ResponseWithAllElementsWhenTheListHasNoTotalAndEndsWithTheStatusCode204() {
		String result = execute("getItemsWithoutATotal_1", Optional.empty());

		assertIdsOf5Items("done 204 ", result);
		assertEquals(List.of("GET /open-items", "GET /open-items?cursor=c2", "GET /open-items?cursor=c3",
				"GET /open-items?cursor=c4"), requestsAtTheExternalSystem());
	}

	/** The first response has the {@code id} as a number. The second node also reads the request of the first one. */
	@Test
	void sendGivesTheExternalSystemANumberWhenABodyValueIsTheIdOfTheFirstResponse() {
		List<String> results = executeRun("createTicket_1", "copyTicket_1");

		assertEquals(List.of("done 201 { \"id\": 4711 }", "done 201 { \"id\": 4711 }"), results);
		LoggedRequest copy = externalSystem.findAll(postRequestedFor(urlEqualTo("/tickets"))).getLast();
		assertAll(() -> assertEquals(JsonFixture.valueOf("""
				{ "original": 4711, "subject": "Copy of Router 7 in A 7", "urgent": false }"""),
				JsonFixture.valueOf(new String(copy.getBody(), StandardCharsets.UTF_8))),
				() -> assertEquals("Ticket 4711", copy.getHeader("X-Original")));
	}

	@Test
	void fillGives2ErrorsAndNoRequestWhenAValueIsMissingAndAPathParameterIsEmpty() {
		List<String> lines = executeRun("getTexts_1", "updateTicketWithoutValues_1").getLast()
			.lines()
			.map(String::strip)
			.toList();

		assertAll(() -> assertEquals(3, lines.size(), "the first line and 1 line for each error"),
				() -> assertEquals("incorrect", lines.getFirst()),
				() -> assertTrue(lines.get(1).startsWith(
						"/draft/nodes/updateTicketWithoutValues_1/request/path/ticketId incorrect-value: ")),
				() -> assertTrue(lines.get(2).startsWith(
						"/draft/nodes/updateTicketWithoutValues_1/request/body/CI missing-value no-place: ")),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	/** The connector has an item {@code token}, which gives its value only to the header of the node. */
	@Test
	void sendGivesTheExternalSystemTheSameTextWhenAValueHasTheFormOfAPlaceholder() {
		String result = executeRun("getTexts_1", "createTicketWithAPlaceholderText_1").getLast();

		assertEquals("done 201 { \"id\": 4711 }", result);
		assertEquals(List.of("POST /login", "POST /tickets"), requestsAtTheExternalSystem());
		externalSystem.verify(1, postRequestedFor(urlEqualTo("/tickets")).withRequestBody(equalToJson("""
				{ "text": "{token}" }"""))
			.withHeader("Authorization", equalTo("Bearer " + TOKENS.getFirst())));
	}

	/** The host is the other name of the external system, so a request would arrive there. */
	@Test
	void fillGivesNewAddressAndNoRequestWhenAResponseGivesTheHostOfTheUrl() {
		String result = executeRun("getTexts_1", "getPrivateFromTheHostOfAResponse_1").getLast();
		List<String> lines = result.lines().map(String::strip).toList();

		assertAll(() -> assertEquals(2, lines.size(), "the first line and 1 line for the error"),
				() -> assertTrue(
						lines.get(1).startsWith("/draft/nodes/getPrivateFromTheHostOfAResponse_1/url new-address: ")),
				() -> assertFalse(result.contains(otherHost()), "the value in the message"),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	@Test
	void sendGivesTheExternalSystemTheSecretWhenAnExpressionOfAHeaderHasASecretGlobalVariable() {
		String result = executeRun("createTicketWithASecret_1").getFirst();

		assertEquals("done 201 { \"id\": 4711 }", result);
		externalSystem.verify(1, postRequestedFor(urlEqualTo("/tickets"))
			.withHeader("Authorization", equalTo("Bearer " + SECRET)));
	}

	/** The preparation knows only the addresses of the secret and not its value. */
	@Test
	void prepareGivesNewAddressAndNoRequestWhenTheSecretGlobalVariableHasNoAddress() {
		NodeInput node = withSecretVariable(inputOf("createTicketWithASecret_1", DEFAULT_MAX_PAGES), SECRET_VARIABLE);

		List<String> lines = execute(node, Optional.empty()).lines().map(String::strip).toList();

		assertAll(() -> assertEquals(2, lines.size(), "the first line and 1 line for the error"),
				() -> assertTrue(
						lines.get(1).startsWith("/draft/nodes/createTicketWithASecret_1/url new-address: ")),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	/** The host is the other name of the external system, so the secret would arrive there. */
	@Test
	void fillGivesNewAddressAndTheRunReadsNoSecretWhenAResponseGivesTheHostOfTheUrl() {
		String result = executeRun("getTexts_1", "createTicketWithASecretAtTheHostOfAResponse_1").getLast();
		List<String> lines = result.lines().map(String::strip).toList();

		assertAll(() -> assertEquals(2, lines.size(), "the first line and 1 line for the error"),
				() -> assertTrue(lines.get(1).startsWith(
						"/draft/nodes/createTicketWithASecretAtTheHostOfAResponse_1/url new-address: ")),
				() -> assertEquals(0, secretReads.get(), "the reads of the secret"),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	@Test
	void prepareGivesSecretPlaceWithoutARoundAndNoRequestWhenTheBodyHasTheSecret() {
		List<String> lines = execute("createTicketWithASecretInTheBody_1", Optional.empty()).lines()
			.map(String::strip)
			.toList();

		assertAll(() -> assertEquals(2, lines.size(), "the first line and 1 line for the error"),
				() -> assertTrue(lines.get(1).startsWith(
						"/draft/nodes/createTicketWithASecretInTheBody_1/request/body/key secret-place: ")),
				() -> assertTrue(lines.get(1).endsWith(" (round [])"), lines.get(1)),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	/** The body of the first request got no secret, so the second node can read it and has only 1 error. */
	@Test
	void fillGivesSecretInRequestAndNoRequestWhenALaterNodeReadsTheHeaderWithTheSecret() {
		List<String> results = executeRun("createTicketWithASecret_1", "copyTheHeaders_1");
		List<String> lines = results.getLast().lines().map(String::strip).toList();

		assertAll(() -> assertEquals("done 201 { \"id\": 4711 }", results.getFirst()),
				() -> assertEquals(2, lines.size(), "the first line and 1 line for the error"),
				() -> assertTrue(
						lines.get(1).startsWith("/draft/nodes/copyTheHeaders_1/request/header/X-Copy secret-in-request: ")),
				() -> assertFalse(results.toString().contains(SECRET), "the secret in a result"),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	/** @param start the start of the result: the kind and the status code */
	private static void assertIdsOf5Items(String start, String result) {
		assertTrue(result.startsWith(start), result);
		Map<?, ?> body = (Map<?, ?>) JsonFixture.valueOf(result.substring(start.length()));
		assertEquals(JsonFixture.valueOf("[ { \"id\": 1 }, { \"id\": 2 }, { \"id\": 3 }, { \"id\": 4 }, { \"id\": 5 } ]"),
				body.get("items"));
	}

	private static void assertAllItems(String result) {
		String done = "done 200 ";
		assertTrue(result.startsWith(done), result);
		assertEquals(JsonFixture.valueOf("""
				{ "items": [ { "id": 1 }, { "id": 2 }, { "id": 3 }, { "id": 4 }, { "id": 5 } ], "total": 5 }"""),
				JsonFixture.valueOf(result.substring(done.length())));
	}

	/**
	 * Executes the nodes in 1 run, in their order. The run gets the references of the prepared nodes, and the result of each
	 * node. It prints the requests of each node and its result.
	 *
	 * @return the result of each node
	 */
	private List<String> executeRun(String... aliases) {
		Map<String, PreparedNode> nodes = new LinkedHashMap<>();
		for (String alias : aliases) {
			nodes.put(alias, preparedOperation(action, inputOf(alias, DEFAULT_MAX_PAGES)));
		}
		RunStart start = new RunStart(RunFixture.DEFAULT_LIMITS,
				nodes.keySet().stream().map(alias -> (OrderEntry) new Step(alias)).toList(),
				nodes.entrySet()
					.stream()
					.collect(Collectors.toMap(Map.Entry::getKey, node -> node.getValue().references())), Map.of(),
				Optional.empty(), Map.of(), Map.of(SECRET_VARIABLE, () -> {
					secretReads.incrementAndGet();
					return SECRET;
				}), Map.of());
		List<String> results = new ArrayList<>();
		RunKeptValues kept = aRun();
		try (ExecutionData data = new ExecutionData(EVALUATION_THREADS, start)) {
			nodes.forEach((alias, prepared) -> {
				externalSystem.resetRequests();
				NodeResult result = switch (action.fill(prepared, List.of(), data.viewOf(alias, List.of()),
						noElementForm(), Optional.empty())) {
					case FilledNode filled ->
						send(action, filled, kept, FakeNodeSecrets.withProtectedValue("password", PASSWORD),
								new RunStop());
					case IncorrectNode incorrect -> incorrect;
				};
				if (result instanceof NodeResult.Done done) {
					data.nodeEnded(alias, List.of(), RequestFixture.request(done.filledRequest().parts()), done.response());
				}
				results.add(textOf(result));
				print(alias, results.getLast());
			});
		}
		return results;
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
		return resultOf(node(alias, jsonOf(alias), connector.build()), prepared -> send(action, prepared, List.of(), run,
				FakeNodeSecrets.withProtectedValue("password", PASSWORD)));
	}

	/** Executes the node 1 time, and prints the requests of this execution and the result. */
	private String execute(String alias, Optional<RequestProxy> proxy) {
		return execute(inputOf(alias, DEFAULT_MAX_PAGES), proxy);
	}

	private String execute(NodeInput node, Optional<RequestProxy> proxy) {
		externalSystem.resetRequests();
		FakeNodeSecrets secrets = new FakeNodeSecrets(Map.of("password", PASSWORD), () -> proxy);
		String result = resultOf(node, prepared -> send(action, prepared, List.of(), aRun(), secrets));
		print(node.alias(), result);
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
			.replace("OTHER", "http://" + otherHost())
			.replace("CLOSED", closedSystem);
	}

	/** Prints the title, each request since the last reset, and the result. */
	private static void print(String title, String result) {
		System.out.println(title);
		externalSystem.findAll(anyRequestedFor(anyUrl())).forEach(NodeRequestExampleTest::print);
		System.out.println("  the result: " + result);
	}

	/**
	 * @param maxPages the limit of the run for the pages of 1 list
	 * @return the node, with its connector when it names an operation, and else in a run with the secret global variable
	 */
	private static NodeInput inputOf(String alias, int maxPages) {
		String json = jsonOf(alias);
		Object operation = ((Map<?, ?>) JsonFixture.valueOf(json)).get("operation");
		if (operation == null) {
			return withSecretVariable(node(alias, json), SECRET_VARIABLE, systemUrl());
		}
		NodeConnector connector = aConnector(systemUrl()).withResponses(response("200", OPERATIONS.get(operation)))
			.withPagination(PAGINATIONS.get(operation))
			.build();
		return node(alias, json, RunFixture.DEFAULT_LIMITS, maxPages, connector);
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

	/**
	 * For example {@code status-code 404}, then the response body and the message. Each error of a node has a line, which
	 * ends with its round. A missing value also has its reason.
	 */
	private static String textOf(NodeResult result) {
		return switch (result) {
			case NodeResult.Done done -> "done " + done.response().statusCode() + " " + done.response().body();
			case NodeResult.Divided _ -> throw new AssertionError("The node has no split.");
			case NodeResult.FailedRequest failed -> nameOf(failed.code()) + " " + failed.statusCode() + " "
					+ (failed.response() == null ? "without a response" : failed.response().body()) + ": "
					+ failed.message();
			case NodeResult.Stopped _ -> throw new AssertionError("Nothing stops the run.");
			case IncorrectNode incorrect -> "incorrect" + incorrect.errors().stream()
				.map(error -> "\n    " + error.path() + " " + nameOf(error.code())
						+ (error.reason() == null ? "" : " " + nameOf(error.reason())) + ": " + error.message()
						+ " (round " + error.round() + ")")
				.collect(Collectors.joining());
		};
	}

	/** For example {@code status-code}. */
	private static String nameOf(Enum<?> constant) {
		return constant.name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	/** Another host name of the external system, with its port. */
	private static String otherHost() {
		return "localhost:" + externalSystem.port();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
