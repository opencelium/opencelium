package io.opencelium.execution.node;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.assertDivided;
import static io.opencelium.execution.testsupport.assertion.SplitAssertions.divided;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.answerInOrder;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.numbers;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.ticketsIn;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.withTickets;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/// Each node sends 3 requests with 1 ticket.
@Timeout(60)
class NodeSplitSecretsTest {

	private static final String LOGIN = "POST /login";

	private static final String SEND = "POST /tickets";

	private static final String TOKEN = "{#global.token}";

	private static final String PROXY_USERNAME = "oc-proxy";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private static TestProxy proxy;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final String secret = "Secret-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystemAndTheProxy() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
		proxy = new TestProxy();
	}

	@AfterAll
	static void stopTheExternalSystemAndTheProxy() {
		proxy.close();
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswerEachOne() {
		proxy.reset();
		answerInOrder(externalSystem, 200, 200, 200);
	}

	/// In a real run, the secret has the same value for each request. Another one for each question shows that the node
	/// keeps no plaintext between 2 requests.
	@ParameterizedTest
	@ValueSource(strings = { "\"Bearer {#global.token}\"", "{ \"$oc_expr\": \"concat('Bearer ', {#global.token})\" }" })
	void sendAsksForTheSecretGlobalVariableAgainForEachRequest(String header) {
		FakeRunValues answers = withTickets(3).withSecret(TOKEN, secret);
		AtomicInteger questions = new AtomicInteger();
		RunValues values = question -> switch (answers.answer(question)) {
			case ValueAnswer.Value(Object value, boolean isSecret) when isSecret ->
				new ValueAnswer.Value(value + "-" + questions.incrementAndGet(), true);
			case ValueAnswer other -> other;
		};

		send(aRequest("\"header\": { \"Authorization\": " + header + " }, "), values, FakeNodeSecrets.none());

		List<String> headers = headersOfTheRequests("Authorization");
		assertEquals(3, new HashSet<>(headers).size(), "the different values of the header");
		assertEquals(3, headers.stream().filter(value -> value.startsWith("Bearer " + secret)).count(),
				"the requests with the secret");
	}

	@Test
	void sendGivesEachRequestTheProtectedItemWhenAHeaderHasIt() {
		send(anOperation("\"header\": { \"X-Key\": \"{password}\" }, "), withTickets(3),
				FakeNodeSecrets.withProtectedValue("password", secret));

		assertEquals(Collections.nCopies(3, secret), headersOfTheRequests("X-Key"));
	}

	/// The request client zeroes the proxy password after each send.
	@ParameterizedTest(name = "an operation node: {0}")
	@ValueSource(booleans = { true, false })
	void sendGivesTheProxyItsPasswordForEachRequest(boolean anOperationNode) {
		proxy.requireCredentials(PROXY_USERNAME, secret);
		FakeNodeSecrets secrets = FakeNodeSecrets.withProxy(() -> Optional.of(new RequestProxy(
				new ProxyAddress("127.0.0.1", proxy.port()), PROXY_USERNAME, secret.getBytes(StandardCharsets.UTF_8),
				List.of())));

		send(anOperationNode ? anOperation("") : aRequest(""), withTickets(3), secrets);

		assertEquals(Collections.nCopies(3,
				new ProxyRequest("POST", systemUrl() + TICKETS_PATH, TestProxy.basicAuthorization(PROXY_USERNAME, secret))),
				proxy.requests());
	}

	@Test
	void sendSendsTheLogin1TimeWhenItSends3Requests() {
		send(aNodeWithALogin(), withTickets(3), FakeNodeSecrets.withProtectedValue("password", secret));

		assertEquals(List.of(LOGIN, SEND, SEND, SEND), requestsAtTheExternalSystem());
	}

	/// 1 repeat for the full node would leave the tickets of the third request out.
	@Test
	void sendSendsTheLoginAgain1TimeForEachRequestWhen2RequestsGet401() {
		answerInOrder(externalSystem, 200, 401, 200, 401, 200);

		send(aNodeWithALogin(), withTickets(3), FakeNodeSecrets.withProtectedValue("password", secret));

		assertEquals(List.of(LOGIN, SEND, SEND, LOGIN, SEND, SEND, LOGIN, SEND), requestsAtTheExternalSystem());
		assertEquals(List.of(numbers(1, 1), numbers(2, 2), numbers(2, 2), numbers(3, 3), numbers(3, 3)),
				ticketsIn(externalSystem));
	}

	/// An external system chooses the elements, so a placeholder in them must never get the value of an item.
	@Test
	void sendSendsThePlaceholderOfAnElementAsTextWhenItNamesAProtectedItem() {
		send(anOperation("\"header\": { \"X-Key\": \"{password}\" }, "),
				new FakeRunValues().withValue(TICKETS, List.of("{password}", TOKEN, "\\{password}")),
				FakeNodeSecrets.withProtectedValue("password", secret));

		assertEquals(List.of(List.of("{password}"), List.of(TOKEN), List.of("\\{password}")), ticketsIn(externalSystem));
	}

	@Test
	void sendGivesAResultWithoutAValueOfAnElementWhenTheSecondRequestFails() {
		answerInOrder(externalSystem, 200, 404);

		NodeResult result = send(aRequest(""),
				new FakeRunValues().withValue(TICKETS, List.of(HIDDEN + "-1", HIDDEN + "-2", HIDDEN + "-3")),
				FakeNodeSecrets.none());

		assertDivided(3, 1, 1, List.of("request 1 STATUS_CODE 404"), result);
		assertAll(
				() -> assertFalse(divided(result).errors().getFirst().message().contains(HIDDEN),
						"a value of an element in the message"),
				() -> assertFalse(result.toString().contains(HIDDEN), "a value of an element in the result"));
		assertEquals(List.of(List.of(HIDDEN + "-1"), List.of(HIDDEN + "-2")), ticketsIn(externalSystem));
	}

	private NodeResult send(NodeInput node, RunValues values, FakeNodeSecrets secrets) {
		return sendWithRepeats(action, withSplit(node, inPartsOf(1)), List.of(), values,
				new RunKeptValues(InstantSource.system()), secrets,
				new FakeWait(new MovedClock(Instant.parse("2030-01-02T02:00:00Z"))));
	}

	private static NodeInput aNodeWithALogin() {
		return anOperation("\"header\": { \"Authorization\": \"{bearer}\" }, ");
	}

	/// The fields are the ones of `request` before the body, each with a comma after it.
	private static NodeInput anOperation(String fields) {
		return node("createTickets_1",
				operationOf("POST", "{url}" + TICKETS_PATH,
						"\"request\": { " + fields + "\"body\": { \"tickets\": \"" + TICKETS + "\" } }"),
				NodeConnectorFixture.aConnector(systemUrl()).build());
	}

	/// The fields are the ones of `request` before the body, each with a comma after it.
	private static NodeInput aRequest(String fields) {
		return withSecretVariable(node("createTickets_1", """
				{ "type": "request", "method": "POST", "url": "%s",
				  "request": { %s "body": { "tickets": "%s" } } }"""
			.formatted(systemUrl() + TICKETS_PATH, fields, TICKETS)), "token", systemUrl());
	}

	private static List<String> headersOfTheRequests(String name) {
		return externalSystem.findAll(anyRequestedFor(urlPathEqualTo(TICKETS_PATH)))
			.stream()
			.map(request -> request.getHeader(name))
			.toList();
	}

	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl())).stream().map(NodeSplitSecretsTest::textOf).toList();
	}

	private static String textOf(LoggedRequest request) {
		return request.getMethod() + " " + request.getUrl();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

}
