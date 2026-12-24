package io.opencelium.execution.node;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;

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
 * In a URL, {@code SYSTEM} is the external system, and {@code CLOSED} is a port without a server. The external system
 * gives these answers:
 * <ul>
 * <li>{@code POST /tickets}: the status code 201 and a JSON body with an {@code id}</li>
 * <li>{@code GET /missing}: the status code 404 and a JSON body</li>
 * <li>{@code GET /tickets/<id>}: the status code 200 and a JSON body with an {@code id}</li>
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
	}

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private static String closedSystem;

	private final NodeAction action = new NodeAction(new RequestClient(EVALUATION_THREADS));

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
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
			closedSystem = "http://127.0.0.1:" + socket.getLocalPort();
		}
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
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

	/** Executes the node 1 time, and prints the requests of this execution and the result. */
	private String execute(String alias, Optional<RequestProxy> proxy) {
		externalSystem.resetRequests();
		String json = NODES.get(alias).replace("SYSTEM", systemUrl()).replace("CLOSED", closedSystem);
		String result = textOf(switch (action.prepare(node(alias, json))) {
			case PreparedNode prepared -> action.send(prepared, List.of(), () -> proxy);
			case IncorrectNode incorrect -> incorrect;
		});
		System.out.println(alias);
		externalSystem.findAll(anyRequestedFor(anyUrl())).forEach(NodeRequestExampleTest::print);
		System.out.println("  the result: " + result);
		return result;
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
