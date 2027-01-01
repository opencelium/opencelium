package io.opencelium.execution.node;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer.Continue;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.aConnector;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The process ends during a try of a node with `retry`, or during the wait before one. The next process continues with the
/// tries that remain. `createCI_1` has a script in a header and in the body: it gives another value in the next process, so a
/// second calculation shows in the request. The waits of the flow are real, so a test can only examine their shortest length.
@Timeout(60)
class NodeRepeatContinuationTest {

	private static final RunEndReport COMPLETED = new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of());

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final String OBJECTS = "/objects";

	private static final String CODE = "return key();";

	private final String apiKey = "Key-" + UUID.randomUUID();

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private EngineWithAWorkingFile engine;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory, FakeRunScriptEngine.returning("\"first\""));
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{}")));
		answerObjectsWith(okJson("{ \"id\": 7 }"));
	}

	@AfterEach
	void stopTheEngine() {
		if (engine != null) {
			engine.close();
		}
	}

	/// The external system can find a second request by the ID in the header. A `GET` goes out again at once, and a `POST` needs 1
	/// of the tries.
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "POST, 1", "GET, 0" })
	void theNodeSendsTheSameRequestAgainWhenItWasOpenAtTheCrash(String method, int repeats) {
		StopPoint openRequest = holdTheRequest(1);
		engine.start(aRun(method, aRetry(3, 1)));
		openRequest.awaitTheThread();

		FakeRunScriptEngine ofTheNextProcess = FakeRunScriptEngine.returning("\"second\"");
		try (EngineWithAWorkingFile next = engine.nextProcess(copyOf(dataDirectory), ofTheNextProcess)) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of(method + " /objects", "GET /reports?id=7"), next.requests());
			assertEquals(repeats, next.reports().endOf("createCI_1").repeats(), "the repeats");
			List<LoggedRequest> both = engine.externalSystem().findAll(anyRequestedFor(urlPathEqualTo(OBJECTS)));
			assertEquals(2, both.size(), "the requests of both processes");
			for (LoggedRequest request : both) {
				assertEquals("{\"title\":\"Ticket 4711\",\"key\":\"first\"}", request.getBodyAsString());
				assertEquals("first", request.getHeader("X-Request-Id"));
				assertEquals(apiKey, request.getHeader("X-Api-Key"));
			}
			assertEquals(List.of(), ofTheNextProcess.runs(), "the scripts of the next process");
		}
		finally {
			openRequest.letItGoOn();
		}
	}

	/// The file has no token and no password, so the next process gets the token again.
	@Test
	void theNodeSendsItsLoginAndTheSameRequestAgainWhenThePostOfAnOperationWasOpenAtTheCrash() {
		String password = "Password-" + UUID.randomUUID();
		engine.externalSystem()
			.stubFor(any(urlPathEqualTo("/login")).withHeader("X-Password", equalTo(password))
				.willReturn(okJson("{ \"token\": \"Token-4711\" }")));
		NodeConnectorFixture connector = aConnector(engine.url());
		StopPoint openRequest = new StopPoint();
		engine.duringTheRequestTo(OBJECTS, openRequest);
		engine.start(WorkflowFixture.withOrder(new Step("createCI_1"))
			.withNode("createCI_1", NodeFixture.operationOf("POST", "{url}/objects", aRetry(3, 1) + """
					, "request": { "header": { "Authorization": "{bearer}" },
					               "body": { "team": "{team}", "key": %s } }""".formatted(NodeFixture.scriptOf(CODE))))
			.withConnector("tickets", engine.withThePassword(connector, password))
			.withOperation("createCI_1", connector.operation())
			.jobMessage());
		openRequest.awaitTheThread();
		assertSentTheObjectWithTheToken(1);

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of("POST /login", "POST /objects"), next.requests());
			assertSentTheObjectWithTheToken(2);
		}
		finally {
			openRequest.letItGoOn();
		}
	}

	/// The waits before the second and the third try have 1 second and 2 seconds.
	@Test
	void theRunFailsAfterTheThirdTryWhenTheFirstOneOf3WasLost() {
		StopPoint openRequest = holdTheRequest(1);
		engine.start(aRun("POST", aRetry(3, 1)));
		openRequest.awaitTheThread();
		answerObjectsWith(aResponse().withStatus(503));

		try (EngineWithAWorkingFile next = theNextProcess()) {
			long start = System.nanoTime();
			RunEndReport end = next.continueToTheEnd();

			assertTrue(System.nanoTime() - start >= Duration.ofSeconds(3).toNanos(), "the 2 waits");
			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 status-code");
			assertNamesTheTries(3, end.errors().getFirst().message());
			assertEquals(2, next.reports().endOf("createCI_1").repeats(), "the repeats");
			assertEquals(List.of("POST /objects", "POST /objects"), next.requests());
		}
		finally {
			openRequest.letItGoOn();
		}
	}

	/// The first try got the status code 503, and the second one is lost.
	@ParameterizedTest(name = "onError {0}")
	@CsvSource({ "stop, FAILED, ''", "continue, COMPLETED, GET /reports" })
	void theNodeFailsWithRequestLostAndSendsNothingWhenItsLastTryWasOpenAtTheCrash(String onError, RunEndState state,
			String laterRequest) {
		answerObjectsWith(aResponse().withStatus(503));
		StopPoint secondTry = holdTheRequest(2);
		engine.start(aRun("POST", aRetry(2, 1) + ", \"onError\": \"" + onError + "\""));
		secondTry.awaitTheThread();

		try (EngineWithAWorkingFile next = theNextProcess()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(state, end.state());
			List<ReportedError> errors = state == RunEndState.FAILED ? end.errors() : end.acceptedErrors();
			assertErrors(errors, "createCI_1 /draft/nodes/createCI_1 request-lost");
			assertNamesTheTries(2, errors.getFirst().message());
			assertEquals(1, next.reports().endOf("createCI_1").repeats(), "the repeats");
			assertEquals(503, next.reports().endOf("createCI_1").statusCode(), "the status code of the first try");
			assertEquals(laterRequest.isEmpty() ? List.of() : List.of(laterRequest), next.requests());
		}
		finally {
			secondTry.letItGoOn();
		}
	}

	@Test
	void theNodeFailsWithRequestLostWhenEachOfIts2TriesWasOpenAtACrash() {
		StopPoint firstTry = holdTheRequest(1);
		engine.start(aRun("POST", aRetry(2, 1)));
		firstTry.awaitTheThread();
		Path ofTheSecondProcess = copyOf(dataDirectory);

		try (EngineWithAWorkingFile second = engine.nextProcess(ofTheSecondProcess)) {
			StopPoint secondTry = new StopPoint();
			second.duringTheRequestTo(OBJECTS, secondTry);
			second.answerEachSavedRun(new Continue());
			secondTry.awaitTheThread();

			try (EngineWithAWorkingFile third = second.nextProcess(copyOf(ofTheSecondProcess))) {
				RunEndReport end = third.continueToTheEnd();

				assertEquals(RunEndState.FAILED, end.state());
				assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 request-lost");
				assertNamesTheTries(2, end.errors().getFirst().message());
				assertEquals(1, third.reports().endOf("createCI_1").repeats(), "the repeats");
				assertEquals(List.of(), third.requests(), "the requests of the third process");
			}
			finally {
				secondTry.letItGoOn();
			}
		}
		finally {
			firstTry.letItGoOn();
		}
	}

	/// A lost `GET` is no try, so the second try goes out again. After its failure, no try remains.
	@Test
	void theNodeSendsOnlyItsSecondTryAgainWhenTheLastTryOfAGetWasOpenAtTheCrash() {
		answerObjectsWith(aResponse().withStatus(503));
		StopPoint secondTry = holdTheRequest(2);
		engine.start(aRun("GET", aRetry(2, 1)));
		secondTry.awaitTheThread();

		try (EngineWithAWorkingFile next = theNextProcess()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 status-code");
			assertNamesTheTries(2, end.errors().getFirst().message());
			assertEquals(1, next.reports().endOf("createCI_1").repeats(), "the repeats");
			assertEquals(List.of("GET /objects"), next.requests());
		}
		finally {
			secondTry.letItGoOn();
		}
	}

	/// The wait has 300 seconds from `delaySeconds` or from the header. The next process starts 298 seconds after its start.
	@ParameterizedTest(name = "delaySeconds {0}, Retry-After {1}")
	@CsvSource({ "300, ", "1, 300" })
	void theNextTryGoesOutAtTheEndOfTheWaitWhenTheProcessEndedDuringTheWait(int delaySeconds, String retryAfter)
			throws Exception {
		ResponseDefinitionBuilder refused = aResponse().withStatus(429);
		answerObjectsWith(retryAfter == null ? refused : refused.withHeader("Retry-After", retryAfter));
		engine.start(aRun("POST", aRetry(3, delaySeconds)));
		engine.awaitTheRequests(1);
		engine.startThePlannedStop().result();
		assertEquals(List.of(), engine.reports().ended(), "the reports of an end");
		answerObjectsWith(okJson("{ \"id\": 7 }"));

		try (EngineWithAWorkingFile next = theNextProcess()) {
			next.clock().moveTo(NOW.plusSeconds(298));
			long start = System.nanoTime();
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertTrue(System.nanoTime() - start >= Duration.ofSeconds(2).toNanos(), "the last 2 seconds of the wait");
			assertEquals(1, next.reports().endOf("createCI_1").repeats(), "the repeats");
			assertEquals(List.of("POST /objects", "GET /reports?id=7"), next.requests());
		}
	}

	@Test
	void theNextTryGoesOutAtOnceWhenItsWaitEndedBeforeTheStart() throws Exception {
		answerObjectsWith(aResponse().withStatus(503));
		engine.start(aRun("POST", aRetry(3, 300)));
		engine.awaitTheRequests(1);
		engine.startThePlannedStop().result();
		answerObjectsWith(okJson("{ \"id\": 7 }"));

		try (EngineWithAWorkingFile next = theNextProcess()) {
			next.clock().moveTo(NOW.plusSeconds(3_600));
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(1, next.reports().endOf("createCI_1").repeats(), "the repeats");
			assertEquals(List.of("POST /objects", "GET /reports?id=7"), next.requests());
		}
	}

	/// The clock of the host goes back by 1 hour, so the saved end is 1 hour and 2 seconds away. The stop comes during the
	/// request, because the wait of 2 seconds can end before a stop.
	@Test
	void theNextTryWaitsOnlyTheFullLengthWhenTheClockOfTheHostWentBack() throws Exception {
		answerObjectsWith(aResponse().withStatus(503));
		StopPoint openRequest = holdTheRequest(1);
		engine.start(aRun("POST", aRetry(3, 2)));
		openRequest.awaitTheThread();
		RunningCall<Object> stopping = engine.startThePlannedStop().untilItWaitsOrEnds();
		openRequest.letItGoOn();
		stopping.result();
		assertEquals(List.of(), engine.reports().ended(), "the reports of an end");
		answerObjectsWith(okJson("{ \"id\": 7 }"));

		try (EngineWithAWorkingFile next = theNextProcess()) {
			next.clock().moveTo(NOW.minusSeconds(3_600));
			long start = System.nanoTime();
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertTrue(System.nanoTime() - start >= Duration.ofSeconds(2).toNanos(), "the full wait");
			assertEquals(1, next.reports().endOf("createCI_1").repeats(), "the repeats");
		}
	}

	/// Without this error, nobody sees why the node waited.
	@Test
	void theNodeFailsWithTheErrorOfItsLastTryWhenTheUserStopsTheRunInTheContinuedWait() throws Exception {
		answerObjectsWith(aResponse().withStatus(503));
		engine.start(aRun("POST", aRetry(3, 300)));
		engine.awaitTheRequests(1);
		engine.startThePlannedStop().result();

		try (EngineWithAWorkingFile next = theNextProcess()) {
			RunEndReport end = stopInTheWait(next);

			assertEquals(RunEndState.STOPPED, end.state());
			assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 status-code");
			assertEquals(503, end.errors().getFirst().statusCode());
			assertEquals("node-ended createCI_1 failed 503", next.reports().steps().getLast());
			assertEquals(List.of(), next.requests());
		}
	}

	@Test
	void theNodeFailsWithRequestLostWhenTheUserStopsTheRunInTheWaitAfterTheLostRequest() throws Exception {
		StopPoint openRequest = holdTheRequest(1);
		engine.start(aRun("POST", aRetry(3, 300)));
		openRequest.awaitTheThread();

		try (EngineWithAWorkingFile next = theNextProcess()) {
			RunEndReport end = stopInTheWait(next);

			assertEquals(RunEndState.STOPPED, end.state());
			assertErrors(end.errors(), "createCI_1 /draft/nodes/createCI_1 request-lost");
			assertEquals("node-ended createCI_1 failed null", next.reports().steps().getLast());
			assertEquals(List.of(), next.requests());
		}
		finally {
			openRequest.letItGoOn();
		}
	}

	/// The engine saves no page, so the list starts again, and the lost request counts as 1 try.
	@Test
	void theNodeSendsItsListFromTheFirstPageWhenTheSecondPageOfAPostWasOpenAtTheCrash() {
		Map.of("1", "[ 1, 2 ]", "2", "[ 3 ]", "3", "[]")
			.forEach((page, items) -> engine.externalSystem()
				.stubFor(any(urlPathEqualTo(OBJECTS)).withQueryParam("page", equalTo(page))
					.willReturn(okJson("{ \"items\": " + items + " }"))));
		NodeConnectorFixture connector = aConnector(engine.url())
			.withPagination(new Pagination("page", "page", null, null, null, "body.$.items", null, null));
		StopPoint secondPage = holdTheRequest(2);
		engine.start(WorkflowFixture.withOrder(new Step("getItems_1"), new Step("sendReport_1"))
			.withNode("getItems_1", NodeFixture.operationOf("POST", "{url}/objects", aRetry(3, 1) + """
					, "request": { "query": { "page": 1 } }"""))
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "%s/reports",
					  "request": { "body": "{#getItems_1.rs.body.$.items}" } }""".formatted(engine.url()))
			.withConnector("tickets", engine.withThePassword(connector, "Password-" + UUID.randomUUID()))
			.withOperation("getItems_1", connector.operation())
			.jobMessage());
		secondPage.awaitTheThread();

		try (EngineWithAWorkingFile next = theNextProcess()) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of("POST /objects?page=1", "POST /objects?page=2", "POST /objects?page=3", "POST /reports"),
					next.requests());
			assertEquals(1, next.reports().endOf("getItems_1").repeats(), "the repeats");
			engine.externalSystem()
				.verify(1, postRequestedFor(urlPathEqualTo("/reports")).withRequestBody(equalToJson("[ 1, 2, 3 ]")));
		}
		finally {
			secondPage.letItGoOn();
		}
	}

	private static RunEndReport stopInTheWait(EngineWithAWorkingFile next) throws InterruptedException {
		next.answerEachSavedRun(new Continue());
		next.awaitTheStep("node-started createCI_1");
		RunningCall<RunEndReport> end = RunningCall.start(next::awaitTheEnd);
		assertTrue(end.staysOpenFor(Duration.ofMillis(500)), "the node waits for its next try");

		next.stop(RUN);

		return next.awaitTheEnd();
	}

	private void assertSentTheObjectWithTheToken(int times) {
		engine.externalSystem()
			.verify(times, postRequestedFor(urlPathEqualTo(OBJECTS)).withHeader("Authorization", equalTo("Bearer Token-4711"))
				.withRequestBody(equalToJson("{ \"team\": \"blue\", \"key\": \"first\" }")));
	}

	private static void assertNamesTheTries(int tries, String message) {
		assertTrue(Pattern.compile("\\b" + tries + " tries\\b").matcher(message).find(), message);
	}

	/// Holds the request with this number of the first process, which counts from 1.
	private StopPoint holdTheRequest(int number) {
		StopPoint held = new StopPoint();
		engine.duringTheRequestTo(OBJECTS, () -> {
			if (engine.requests().size() == number) {
				held.run();
			}
		});
		return held;
	}

	private void answerObjectsWith(ResponseDefinitionBuilder answer) {
		engine.externalSystem().stubFor(any(urlPathEqualTo(OBJECTS)).willReturn(answer));
	}

	private static String aRetry(int maxAttempts, int delaySeconds) {
		return "\"retry\": { \"maxAttempts\": " + maxAttempts + ", \"delaySeconds\": " + delaySeconds + " }";
	}

	private JobMessage aRun(String method, String fields) {
		return WorkflowFixture.withOrder(new Step("createCI_1"), new Step("sendReport_1"))
			.withVariable("ticket", 4711)
			.withSecretVariable("apiKey", engine.aSecretVariable("apiKey", apiKey))
			.withNode("createCI_1", """
					{ "type": "request", "method": "%s", "url": "%s/objects", %s,
					  "request": { "header": { "X-Request-Id": %s, "X-Api-Key": "{#global.apiKey}" },
					               "body": { "title": "Ticket {#global.ticket}", "key": %s } } }"""
				.formatted(method, engine.url(), fields, NodeFixture.scriptOf(CODE), NodeFixture.scriptOf(CODE)))
			.withNode("sendReport_1", """
					{ "type": "request", "method": "GET", "url": "%s/reports",
					  "request": { "query": { "id": "{#createCI_1.rs.body.$.id?}" } } }""".formatted(engine.url()))
			.jobMessage();
	}

	private EngineWithAWorkingFile theNextProcess() {
		return engine.nextProcess(copyOf(dataDirectory), FakeRunScriptEngine.returning("\"second\""));
	}

	private Path copyOf(Path files) {
		return WorkingFileCopy.of(files, copies).directory();
	}

}
