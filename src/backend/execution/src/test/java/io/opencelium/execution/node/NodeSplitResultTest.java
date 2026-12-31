package io.opencelium.execution.node;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.workflow.OnError;
import io.opencelium.common.workflow.WhenEmpty;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedRequestResults;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.assertDivided;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withTimeLimit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.answerInOrder;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.json;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.splitOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.ticketsIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.upToBytes;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.withTickets;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/// The node gives the result of each request to the run, so that a later node can read it.
@Timeout(60)
class NodeSplitResultTest {

	private static final String BODY = "{ \"source\": \"nightly\", \"tickets\": \"" + TICKETS + "\" }";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	private final RecordedRequestResults results = new RecordedRequestResults();

	private final String secret = "Secret-" + UUID.randomUUID();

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
	void answerEachRequest() {
		answerInOrder(externalSystem);
		for (int ticket = 1; ticket <= 5; ticket++) {
			answer(ticket, json(200, "{\"id\":" + (9000 + ticket) + "}"));
		}
	}

	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendGivesTheResponseAndTheOwnPartOfTheListOfEachRequestInTheirOrderWhenEachRequestSucceeds(String type) {
		NodeResult result = send(withSplit(aNode(type), inPartsOf(2)), withTickets(5));

		assertDivided(3, 3, 0, List.of(), result);
		assertEquals(List.of("0 done 200", "1 done 200", "2 done 200"), results.texts());
		assertEquals(List.of("{\"id\":9001}", "{\"id\":9003}", "{\"id\":9005}"), bodiesOfTheResponses());
		assertEquals(List.of(valueOf("{ \"source\": \"nightly\", \"tickets\": [ 1, 2 ] }"),
				valueOf("{ \"source\": \"nightly\", \"tickets\": [ 3, 4 ] }"),
				valueOf("{ \"source\": \"nightly\", \"tickets\": [ 5 ] }")), bodiesOfTheRequests());
	}

	/// With all results at the end of the node, the responses of all requests would be in the memory together.
	@ParameterizedTest(name = "a node with the type {0}")
	@ValueSource(strings = { "request", "operation" })
	void sendGivesTheResultOfARequestBeforeTheNextOneGoesOut(String type) {
		List<Integer> sentRequests = new ArrayList<>();
		results.atEachResult(() -> sentRequests.add(ticketsIn(externalSystem).size()));

		send(withSplit(aNode(type), inPartsOf(1)), withTickets(3));

		assertEquals(List.of(1, 2, 3), sentRequests);
	}

	@Test
	void sendGivesOnlyAResponseThatShowsTheFailureWhenRequestsFailAndTheSplitContinues() {
		answer(2, json(404, "{\"reason\":\"No group\"}"));
		answer(3, json(200, "{}").withFixedDelay(3000));

		NodeResult result = send(withTimeLimit(withSplit(aNode("request"), inPartsOf(1, OnError.CONTINUE)), 1),
				withTickets(4));

		assertDivided(4, 2, 2, List.of("request 1 STATUS_CODE 404", "request 2 TIMEOUT"), result);
		assertEquals(List.of("0 done 200", "1 failed 404", "2 failed without a response", "3 done 200"), results.texts());
		assertEquals("{\"reason\":\"No group\"}", bodiesOfTheResponses().get(1));
		assertEquals(List.of(List.of(1), List.of(2), List.of(3), List.of(4)), ticketsOfTheRequests());
	}

	@Test
	void sendGivesNoResultForTheThirdRequestWhenTheSecondOneFailsAndTheSplitStops() {
		answer(2, json(500, "{}"));

		send(withSplit(aNode("operation"), inPartsOf(1, OnError.STOP)), withTickets(3));

		assertEquals(List.of("0 done 200", "1 failed 500"), results.texts());
	}

	/// The response to an authentication step can hold a credential.
	@Test
	void sendGivesAFailedRequestWithoutAResponseWhenAnAuthenticationStepFails() {
		externalSystem.stubFor(post("/login").atPriority(1).willReturn(json(403, "{\"token\":\"" + secret + "\"}")));

		NodeResult result = send(withSplit(aNode("operation"), inPartsOf(1, OnError.CONTINUE)), withTickets(3));

		assertDivided(3, 0, 1, List.of("request 0 STATUS_CODE 403 login"), result);
		assertEquals(List.of("0 failed without a response"), results.texts());
	}

	@Test
	void sendGivesAFailedRequestWithoutAnyPartWhenAnElementIsTooLarge() {
		List<Object> tickets = List.of(1, "x".repeat(1000), 3);

		NodeResult result = send(withSplit(aNode("request"), upToBytes(1000, null, OnError.CONTINUE)),
				new FakeRunValues().withValue(TICKETS, tickets));

		assertDivided(3, 2, 1, List.of("request 1 element 1 ELEMENT_TOO_LARGE"), result);
		assertEquals(List.of("0 done 200", "1 failed without a response", "2 done 200"), results.texts());
		assertEquals(Map.of(), results.all().get(1).request(), "the parts of the request that did not go out");
	}

	@Test
	void sendGives1ResultForEachRequestAfterItsLastTryWhenRequestsHaveMoreThan1Try() {
		answerInOrder(externalSystem, 503, 200, 503, 503, 200);

		NodeResult result = send(withRetry(withSplit(aNode("request"), inPartsOf(1, OnError.CONTINUE)), 2, 5),
				withTickets(3));

		assertDivided(3, 2, 1, List.of("request 1 STATUS_CODE 503"), result);
		assertEquals(List.of("0 done 200", "1 failed 503", "2 done 200"), results.texts());
	}

	@Test
	void sendGivesAResultForTheEmptyListOnlyWhenWhenEmptyIsSend() {
		answerInOrder(externalSystem, 200);

		send(withSplit(aNode("request"), splitOf("$.tickets", 1, WhenEmpty.SKIP)), withTickets(0));

		assertEquals(List.of(), results.texts());

		send(withSplit(aNode("request"), splitOf("$.tickets", 1, WhenEmpty.SEND)), withTickets(0));

		assertEquals(List.of("0 done 200"), results.texts());
		assertEquals(List.of(List.of()), ticketsOfTheRequests());
	}

	/// The result of the full node already has the response of its only request.
	@Test
	void sendGivesNoResultOfARequestWhenTheNodeHasNoSplit() {
		NodeResult result = send(aNode("request"), withTickets(3));

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of(), results.texts());
	}

	@Test
	void sendGivesNoPlaintextOfAHeaderInAResultWhenTheHeaderHasASecretGlobalVariable() {
		NodeInput node = withSecretVariable(node("createTickets_1", """
				{ "type": "request", "method": "POST", "url": "%s",
				  "request": { "header": { "Authorization": "Bearer {#global.token}" }, "body": %s } }"""
			.formatted(systemUrl() + TICKETS_PATH, BODY)), "token", systemUrl());

		send(withSplit(node, inPartsOf(2)), withTickets(3).withSecret("{#global.token}", secret));

		assertEquals(Collections.nCopies(2, new FilledRequest.SecretPart()), results.partsOf("header"));
		assertAll(results.all().stream().map(result -> () -> assertFalse(result.toString().contains(secret))));
	}

	/// The value of the item can be a credential, so a later node reads its placeholder.
	@Test
	void sendGivesThePlaceholderOfAHeaderInEachResultWhenAnOperationNodeHasIt() {
		send(withSplit(aNode("operation"), inPartsOf(2)), withTickets(3));

		assertEquals(Collections.nCopies(2, "{\"Authorization\":\"{bearer}\"}"),
				results.partsOf("header").stream().map(header -> jsonOf(header)).toList());
	}

	/// An external system chooses the elements, so they are only data for a later node too.
	@Test
	void sendGivesTheElementsUnchangedInAResultWhenTheyLookLikePlaceholders() {
		answerInOrder(externalSystem, 200, 200);

		send(withSplit(aNode("operation"), inPartsOf(1)),
				new FakeRunValues().withValue(TICKETS, List.of("{password}", "\\{password}")));

		assertEquals(List.of(List.of("{password}"), List.of("\\{password}")), ticketsOfTheRequests());
	}

	private NodeResult send(NodeInput node, FakeRunValues values) {
		return sendWithRepeats(action, node, values, new RunKeptValues(clock),
				FakeNodeSecrets.withProtectedValue("password", secret), new FakeWait(clock), results);
	}

	private static void answer(int ticket, ResponseDefinitionBuilder response) {
		externalSystem.stubFor(post(TICKETS_PATH)
			.withRequestBody(matchingJsonPath("$.tickets[0]", equalTo(String.valueOf(ticket))))
			.willReturn(response));
	}

	private List<String> bodiesOfTheResponses() {
		return results.all().stream().map(result -> result.response() == null ? "" : result.response().body()).toList();
	}

	/// Through their JSON text, because the Java type of a value is free.
	private List<Object> bodiesOfTheRequests() {
		return results.partsOf("body").stream().map(body -> valueOf(jsonOf(body))).toList();
	}

	private List<Object> ticketsOfTheRequests() {
		return bodiesOfTheRequests().stream().<Object>map(body -> ((Map<?, ?>) body).get("tickets")).toList();
	}

	/// An `operation` node needs the authentication step `login`.
	private static NodeInput aNode(String type) {
		return type.equals("operation")
				? node("createTickets_1",
						operationOf("POST", "{url}" + TICKETS_PATH,
								"\"request\": { \"header\": { \"Authorization\": \"{bearer}\" }, \"body\": " + BODY + " }"),
						NodeConnectorFixture.aConnector(systemUrl()).build())
				: node("createTickets_1", "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + systemUrl()
						+ TICKETS_PATH + "\", \"request\": { \"body\": " + BODY + " } }");
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
