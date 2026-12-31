package io.opencelium.execution.node;

import java.time.Instant;
import java.time.InstantSource;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.inPartsOf;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.withTickets;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The node has 3 requests to send. A stop during a request comes after the external system got it and before its answer.
@Timeout(60)
class NodeSplitStopTest {

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static final OpenRequests OPEN_REQUESTS = new OpenRequests();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final RunStop stop = new RunStop();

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
	void forgetTheRequestsAndAnswerEachOne() {
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(okJson("{ \"token\": \"t-1\" }")));
	}

	@ParameterizedTest(name = "during request {0}")
	@ValueSource(ints = { 1, 2 })
	void sendGivesStoppedAndSendsNoNextRequestWhenTheStopComesDuringARequest(int request) {
		OPEN_REQUESTS.during(request, stop::set);

		NodeResult result = send("\"request\": { \"body\": { \"tickets\": \"" + TICKETS + "\" } }");

		assertInstanceOf(NodeResult.Stopped.class, result);
		assertEquals(request, requestsAtTheExternalSystem().size(), "the requests");
	}

	@Test
	void sendGivesStoppedAndSendsNoNextRequestWhenANodeWithoutAConnectorGetsTheStopDuringARequest() {
		OPEN_REQUESTS.during(2, stop::set);

		NodeResult result = send(aRequestNode(), withTickets(3));

		assertInstanceOf(NodeResult.Stopped.class, result);
		assertEquals(2, requestsAtTheExternalSystem().size(), "the requests");
	}

	/// The examination of a long list must not go on to its end after the interrupt of the thread.
	@Test
	void sendEndsBeforeTheRequestsWhenTheThreadIsInterruptedDuringTheExaminationOfTheList() {
		AtomicInteger highest = new AtomicInteger();
		List<Integer> tickets = new AbstractList<>() {

			@Override
			public Integer get(int index) {
				highest.accumulateAndGet(index, Math::max);
				Thread.currentThread().interrupt();
				return index;
			}

			@Override
			public int size() {
				return 1000;
			}

		};
		try {
			assertThrows(CancellationException.class,
					() -> send(aRequestNode(), new FakeRunValues().withValue(TICKETS, tickets)));
		}
		finally {
			assertTrue(Thread.interrupted(), "the interrupt of the thread is lost");
		}
		assertTrue(highest.get() < 999, "the examination read the full list");
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/// The first request at the external system is the login.
	@Test
	void sendGivesStoppedAndSendsNoSecondPartWhenTheNodeHasALoginAndTheStopComesDuringTheFirstPart() {
		OPEN_REQUESTS.during(2, stop::set);

		NodeResult result = send("""
				"request": { "header": { "Authorization": "{bearer}" }, "body": { "tickets": "%s" } }"""
			.formatted(TICKETS));

		assertInstanceOf(NodeResult.Stopped.class, result);
		assertEquals(List.of("/login", TICKETS_PATH), requestsAtTheExternalSystem());
	}

	/// No work remains, so the stop prevents nothing.
	@Test
	void sendGivesTheUsualResultWhenTheStopComesDuringTheLastRequest() {
		OPEN_REQUESTS.during(3, stop::set);

		NodeResult result = send("\"request\": { \"body\": { \"tickets\": \"" + TICKETS + "\" } }");

		assertFalse(result instanceof NodeResult.Stopped || result instanceof NodeResult.FailedRequest,
				"the result is " + result);
		assertEquals(3, requestsAtTheExternalSystem().size(), "the requests");
	}

	private NodeResult send(String fields) {
		return send(node("createTickets_1", operationOf("POST", "{url}" + TICKETS_PATH, fields),
				NodeConnectorFixture.aConnector(systemUrl()).build()), withTickets(3));
	}

	private static NodeInput aRequestNode() {
		return node("createTickets_1", """
				{ "type": "request", "method": "POST", "url": "%s", "request": { "body": { "tickets": "%s" } } }"""
			.formatted(systemUrl() + TICKETS_PATH, TICKETS));
	}

	private NodeResult send(NodeInput node, RunValues values) {
		return sendWithRepeats(action, withSplit(node, inPartsOf(1)), List.of(), values,
				new RunKeptValues(InstantSource.system()),
				FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()), stop,
				new FakeWait(new MovedClock(Instant.parse("2030-01-02T02:00:00Z"))));
	}

	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl())).stream().map(request -> request.getUrl()).toList();
	}

	private static String systemUrl() {
		return "http://127.0.0.1:" + externalSystem.port();
	}

	/// Does the work of a test before the answer to 1 of the next requests.
	private static final class OpenRequests implements ServeEventListener {

		private final List<Runnable> works = new ArrayList<>();

		/// The number of a request starts at 1.
		synchronized void during(int request, Runnable work) {
			works.clear();
			for (int i = 1; i < request; i++) {
				works.add(() -> {
				});
			}
			works.add(work);
		}

		@Override
		public synchronized void beforeResponseSent(ServeEvent serveEvent, Parameters parameters) {
			if (!works.isEmpty()) {
				works.removeFirst().run();
			}
		}

		@Override
		public String getName() {
			return "open-requests";
		}

	}

}
