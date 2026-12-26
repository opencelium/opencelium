package io.opencelium.execution.node;

import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.JsonFixture;
import io.opencelium.execution.testsupport.fixture.LargeCalculation;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendUntilTheStop;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withCalculationLimits;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * After the stop of its run, a node sends no new request:
 * <ul>
 * <li>no first request, also no authentication step</li>
 * <li>no request after an authentication step, also when another node sends this step</li>
 * <li>no request for the next page of a list, and no repeat after the status code 401 for a kept value</li>
 * </ul>
 * The node is then stopped, with the status code of the last response to a request of its own. The stop also ends a
 * calculation of a header with a secret global variable, and its wait for memory.
 * <p>
 * An open request comes to its end. When the node has no other request after it, the node has its usual result.
 * <p>
 * The external system is a WireMock server on the loopback address. {@code GET /items} gives 5 array elements in pages of 2,
 * with the status codes 206, 203 and 200. A stop during a request comes after the external system got the request and before
 * its answer. The connector and its step {@code login} are the ones of {@link NodeConnectorFixture}.
 */
@Timeout(60)
class NodeActionStopTest {

	private static final String LOGIN = "POST /login";

	private static final String PRIVATE = "GET /private";

	private static final String FIRST_PAGE = "/items?startAt=0";

	private static final String SECOND_PAGE = "/items?startAt=2";

	private static final String THIRD_PAGE = "/items?startAt=4";

	private static final Pagination BY_OFFSET = new Pagination("offset", "startAt", null, null, null, "body.$.items",
			"body.$.total", null);

	/** The reference to the secret in a header that only the send can calculate. */
	private static final String TOKEN = "{#global.token}";

	/** The calculations of a process with this heap share 100 MB, and 1 calculation can have most of it. */
	private static final long HEAP = 400L * MB;

	/** The calculation ends itself only long after the longest wait of a test for a result, which is 10 seconds. */
	private static final CalculationLimits MUCH_TIME = new CalculationLimits(Integer.MAX_VALUE, 50);

	private static final long LONGEST_WAIT_SECONDS = 10;

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static final OpenRequests OPEN_REQUESTS = new OpenRequests();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final RunStop stop = new RunStop();

	/** The kept values of the connector in the run of the test. */
	private final RunKeptValues kept = new RunKeptValues(InstantSource.system());

	private final FakeNodeSecrets secrets = FakeNodeSecrets.withProtectedValue("password",
			"Password-" + UUID.randomUUID());

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(
				options().bindAddress("127.0.0.1").dynamicPort().extensions(OPEN_REQUESTS));
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswerEachPath() {
		OPEN_REQUESTS.forget();
		externalSystem.resetAll();
		externalSystem.stubFor(post("/session").willReturn(json(200, "{ \"session\": \"s-1\" }")));
		externalSystem.stubFor(post("/login").willReturn(json(200, "{ \"token\": \"t-1\" }")));
		externalSystem.stubFor(get("/private").willReturn(json(200, "{ \"id\": 4711 }")));
		externalSystem.stubFor(get(FIRST_PAGE).willReturn(page(206, "1, 2")));
		externalSystem.stubFor(get(SECOND_PAGE).willReturn(page(203, "3, 4")));
		externalSystem.stubFor(get(THIRD_PAGE).willReturn(page(200, "5")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a request node", "an operation node", "an operation node with a login", "a list" })
	void sendGivesStoppedAndSendsNothingWhenTheStopComesBeforeTheFirstRequest(String kind) {
		PreparedNode node = switch (kind) {
			case "a request node" -> aRequestNode();
			case "an operation node" -> anOperationNode("{}", aConnector());
			case "an operation node with a login" -> aNodeWithALogin(aConnector());
			default -> aList();
		};
		stop.set();

		NodeResult result = send(node);

		assertEquals(new NodeResult.Stopped(null), result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** The step {@code login} sends the session ID of the step {@code session}. */
	@ParameterizedTest(name = "during {0}")
	@CsvSource({ "/session, POST /session", "/login, POST /session POST /login" })
	void sendGivesStoppedWithoutAStatusCodeWhenTheStopComesDuringAnAuthenticationStep(String step, String requests) {
		NodeConnectorFixture connector = aConnector().withPrivateItem("sessionId", "{#session.body.$.session}")
			.withSteps(step("session", "{url}/session"),
					step("login", "{url}/login", new Header("X-Session", null, "{sessionId}")));
		OPEN_REQUESTS.during(step, stop::set);

		NodeResult result = send(aNodeWithALogin(connector));

		assertEquals(new NodeResult.Stopped(null), result);
		assertEquals(requests, String.join(" ", requestsAtTheExternalSystem()));
	}

	/** The second node waits for the login of the first one, so that the connector gets 1 login for the 2 nodes. */
	@Test
	void sendGives2StoppedNodesWhenTheStopComesDuringTheLoginThatBothNodesNeed() throws Exception {
		StopPoint login = new StopPoint();
		OPEN_REQUESTS.during("/login", login);
		PreparedNode node = aNodeWithALogin(aConnector().withLifetime("token", 3600));
		RunningCall<NodeResult> first = RunningCall.start(() -> send(node));
		RunningCall<NodeResult> second;
		try {
			await(() -> requestsAtTheExternalSystem().contains(LOGIN), first);
			second = RunningCall.start(() -> send(node)).untilItWaits();
			stop.set();
		}
		finally {
			login.letItGoOn();
		}

		assertEquals(new NodeResult.Stopped(null), first.result());
		assertEquals(new NodeResult.Stopped(null), second.result());
		assertEquals(List.of(LOGIN), requestsAtTheExternalSystem());
	}

	@ParameterizedTest(name = "during {0}")
	@CsvSource({ FIRST_PAGE + ", 206, 1", SECOND_PAGE + ", 203, 2" })
	void sendGivesStoppedWithTheStatusCodeOfTheLastPageWhenTheStopComesDuringAPage(String page, int statusCode,
			int pages) {
		OPEN_REQUESTS.during(page, stop::set);

		NodeResult result = send(aList());

		assertEquals(new NodeResult.Stopped(statusCode), result);
		assertEquals(List.of("GET " + FIRST_PAGE, "GET " + SECOND_PAGE).subList(0, pages), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesTheFullListWhenTheStopComesDuringTheLastPage() {
		OPEN_REQUESTS.during(THIRD_PAGE, stop::set);

		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, send(aList()));

		assertEquals(200, done.response().statusCode());
		assertEquals(JsonFixture.valueOf("{ \"items\": [ 1, 2, 3, 4, 5 ], \"total\": 5 }"),
				JsonFixture.valueOf(done.response().body()));
	}

	@Test
	void sendGivesTheResponseWhenTheStopComesDuringTheOnlyRequest() {
		OPEN_REQUESTS.during("/private", stop::set);

		NodeResult.Done done = assertInstanceOf(NodeResult.Done.class, send(aRequestNode()));

		assertEquals("{ \"id\": 4711 }", done.response().body());
		assertEquals(List.of(PRIVATE), requestsAtTheExternalSystem());
	}

	/** The engine reads the error condition in the response after the stop. */
	@Test
	void sendGivesTheFailedRequestWhenTheStopComesDuringTheOnlyRequestAndAnErrorConditionApplies() {
		externalSystem.stubFor(get("/private").willReturn(json(200, "{ \"error\": \"The ticket is closed.\" }")));
		OPEN_REQUESTS.during("/private", stop::set);

		NodeResult result = send(
				anOperationNode("{}", aConnector().withResponses(response("200", exists("body.$.error")))));

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertEquals(NodeErrorCode.ERROR_CONDITION, failed.code());
		assertEquals(200, failed.statusCode());
	}

	/** Without the stop, the node sends a new login and the request again. */
	@Test
	void sendGivesStoppedWith401AndSendsNoLoginWhenTheStopComesDuringTheRequestThatRefusesTheKeptToken() {
		PreparedNode node = aNodeWithALogin(aConnector().withLifetime("token", 3600));
		assertInstanceOf(NodeResult.Done.class, send(node));
		externalSystem.resetRequests();
		externalSystem.stubFor(get("/private").willReturn(json(401, "{ \"error\": \"the token has ended\" }")));
		OPEN_REQUESTS.during("/private", stop::set);

		NodeResult result = send(node);

		assertEquals(new NodeResult.Stopped(401), result);
		assertEquals(List.of(PRIVATE), requestsAtTheExternalSystem());
	}

	/** The header compares 2 lists of 50 million equal numbers. Without a stop, this needs much more than 10 seconds. */
	@Test
	void sendGivesStoppedAndSendsNothingWhenTheStopComesDuringACalculation() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		FakeRunValues answers = CalculationFixture.comparisonOf(50_000_000).withSecret(TOKEN, "t-1");
		RunValues values = question -> {
			started.countDown();
			return answers.answer(question);
		};
		PreparedNode node = aNodeWithASecretAnd(CalculationFixture.LONG_COMPARISON, MUCH_TIME);

		RunningCall<NodeResult> send = RunningCall
			.start(() -> sendUntilTheStop(action, node, values, null, FakeNodeSecrets.none(), stop));
		await(() -> started.getCount() == 0, send);
		stop.set();

		assertEquals(new NodeResult.Stopped(null), send.result());
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Another calculation of the process keeps the memory until the node has its result. */
	@Test
	void sendGivesStoppedAndSendsNothingWhenTheStopComesDuringTheWaitForMemory() throws Exception {
		Calculation calculation = new Calculation(System::nanoTime, HEAP);
		LargeCalculation other = LargeCalculation.start(calculation, 70, CalculationFixture.DEFAULT_LIMITS)
			.untilItHasMemory();
		CountDownLatch started = new CountDownLatch(1);
		FakeRunValues answers = new FakeRunValues().withSecret(TOKEN, "t-1")
			.withValue(LargeCalculation.LARGE, LargeCalculation.valueOfMb(20));
		RunValues values = question -> {
			started.countDown();
			return answers.answer(question);
		};
		PreparedNode node = aNodeWithASecretAnd(LargeCalculation.LARGE + " exists", CalculationFixture.DEFAULT_LIMITS);

		RunningCall<NodeResult> send = RunningCall.start(() -> sendUntilTheStop(
				actionWith(EVALUATION_THREADS, calculation), node, values, null, FakeNodeSecrets.none(), stop));
		await(() -> started.getCount() == 0, send);
		send.untilItWaits();
		stop.set();

		assertEquals(new NodeResult.Stopped(null), send.result());
		assertEquals(List.of(), requestsAtTheExternalSystem());
		assertCalculated("true", other.letItEnd().result());
	}

	/** Sends a node that needs no value of the run. */
	private NodeResult send(PreparedNode node) {
		return sendUntilTheStop(action, node, new FakeRunValues(), kept, secrets, stop);
	}

	private PreparedNode aRequestNode() {
		return preparedOperation(action, node("getPrivate_1", getOf(systemUrl() + "/private")));
	}

	/** @param header the header of the node, as a JSON object */
	private PreparedNode anOperationNode(String header, NodeConnectorFixture connector) {
		return preparedOperation(action, node("getPrivate_1",
				operationOf("GET", systemUrl() + "/private", "\"request\": { \"header\": " + header + " }"),
				connector.build()));
	}

	private PreparedNode aNodeWithALogin(NodeConnectorFixture connector) {
		return anOperationNode("{ \"Authorization\": \"Bearer {token}\" }", connector);
	}

	private PreparedNode aList() {
		return preparedOperation(action,
				node("getItems_1",
						operationOf("GET", systemUrl() + "/items", "\"request\": { \"query\": { \"startAt\": 0 } }"),
						aConnector().withPagination(BY_OFFSET).build()));
	}

	/**
	 * A {@code request} node with 1 header. The send calculates this header, because it has a secret.
	 *
	 * @param expression an expression without a character that JSON escapes
	 */
	private PreparedNode aNodeWithASecretAnd(String expression, CalculationLimits limits) {
		NodeInput input = withSecretVariable(node("getPrivate_1", """
				{ "type": "request", "method": "GET", "url": "%s/private",
				  "request": { "header": { "X-Token": { "$oc_expr": "concat(%s, %s)" } } } }
				""".formatted(systemUrl(), TOKEN, expression)), "token", systemUrl());
		return preparedOperation(action, withCalculationLimits(input, limits));
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(systemUrl());
	}

	/** @param items the JSON texts of the array elements */
	private static ResponseDefinitionBuilder page(int statusCode, String items) {
		return json(statusCode, "{ \"items\": [ " + items + " ], \"total\": 5 }");
	}

	private static ResponseDefinitionBuilder json(int statusCode, String body) {
		return aResponse().withStatus(statusCode).withHeader("Content-Type", "application/json").withBody(body);
	}

	/** Returns when the node came to this point. A node that ends before that or needs too much time fails the test. */
	private static void await(BooleanSupplier point, RunningCall<NodeResult> node) throws Exception {
		long start = System.nanoTime();
		while (!point.getAsBoolean()) {
			if (node.hasEnded()) {
				throw new AssertionError("The node ended before the stop: " + node.result());
			}
			assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS),
					"the node comes to the point of the stop");
			Thread.onSpinWait();
		}
	}

	/** @return the method and the path of each request, in the order of arrival */
	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()))
			.stream()
			.map(request -> request.getMethod() + " " + request.getUrl())
			.toList();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	/** Does the work of a test while the external system has a request and did not answer it yet. */
	private static final class OpenRequests implements ServeEventListener {

		private final Map<String, Runnable> works = new ConcurrentHashMap<>();

		/** @param url the path and the query of the request */
		void during(String url, Runnable work) {
			works.put(url, work);
		}

		void forget() {
			works.clear();
		}

		@Override
		public void beforeResponseSent(ServeEvent serveEvent, Parameters parameters) {
			Runnable work = works.get(serveEvent.getRequest().getUrl());
			if (work != null) {
				work.run();
			}
		}

		@Override
		public String getName() {
			return "open-requests";
		}

	}

}
