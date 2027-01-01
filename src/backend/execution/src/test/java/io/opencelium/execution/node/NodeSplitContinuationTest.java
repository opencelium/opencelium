package io.opencelium.execution.node;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.SplitFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.badRequest;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.serviceUnavailable;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS_PATH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// The process ends while a node sends 5 tickets in 3 requests. The next process must send no finished request again. The
/// external system gives the object with the ID 100 for tickets 1 and 2, 200 for tickets 3 and 4, and 300 for ticket 5. The later
/// node sends the value of each request.
@Timeout(60)
class NodeSplitContinuationTest {

	private static final RunEndReport COMPLETED = new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of());

	private static final String CODE = "return key();";

	private static final String RETRY = ", \"retry\": { \"maxAttempts\": 3, \"delaySeconds\": 1 }";

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private EngineWithAWorkingFile engine;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory, FakeRunScriptEngine.returning("\"first\""));
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{}")));
		answerTheRequestWith(1, okJson("{ \"id\": 100 }"));
		answerTheRequestWith(3, okJson("{ \"id\": 200 }"));
		answerTheRequestWith(5, okJson("{ \"id\": 300 }"));
	}

	@AfterEach
	void stopTheEngine() {
		if (engine != null) {
			engine.close();
		}
	}

	@Test
	void theNodeSendsTheOpenRequestAndTheLaterOnesWhenThePostOfARepeatWasOpenAtTheCrash() {
		StopPoint secondRequest = holdTheRequest(2);
		engine.start(aRun("POST", "stop", RETRY));
		secondRequest.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of(List.of(3, 4), List.of(5)), ticketsOf(next));
			assertEquals(new RequestCounts(3, 3, 0), next.reports().endOf("createTickets_1").requests());
			assertEquals(1, next.reports().endOf("createTickets_1").repeats(), "the repeats");
			assertTheReport("{ \"ids\": [100, 200, 300], \"failed\": [false, false, false] }");
		}
		finally {
			secondRequest.letItGoOn();
		}
	}

	/// This is no try, so no `retry` is necessary.
	@Test
	void theNodeSendsTheOpenRequestAndTheLaterOnesWhenAGetWasOpenAtTheCrash() {
		StopPoint secondRequest = holdTheRequest(2);
		engine.start(aRun("GET", "stop", ""));
		secondRequest.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of(List.of(3, 4), List.of(5)), ticketsOf(next));
			assertEquals(0, next.reports().endOf("createTickets_1").repeats(), "the repeats");
			assertTheReport("{ \"ids\": [100, 200, 300], \"failed\": [false, false, false] }");
		}
		finally {
			secondRequest.letItGoOn();
		}
	}

	/// The external system answers the first request while the process waits for it. No request is lost.
	@Test
	void theNodeContinuesWithItsNextRequestWhenThePlannedStopCameDuringAnEarlierOne() throws Exception {
		StopPoint firstRequest = holdTheRequest(1);
		engine.start(aRun("POST", "stop", ""));
		firstRequest.awaitTheThread();
		RunningCall<Object> stopping = engine.startThePlannedStop().untilItWaitsOrEnds();
		firstRequest.letItGoOn();
		stopping.result();
		assertEquals(List.of(), engine.reports().ended(), "the reports of an end");
		assertEquals(List.of(List.of(1, 2)), ticketsOf(engine), "the requests before the end of the process");

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of(List.of(3, 4), List.of(5)), ticketsOf(next));
			assertEquals(new RequestCounts(3, 3, 0), next.reports().endOf("createTickets_1").requests());
			assertTheReport("{ \"ids\": [100, 200, 300], \"failed\": [false, false, false] }");
		}
	}

	/// The table of the 2 `onError` fields for a failure of request 2 of 3. The first request is 0.
	@ParameterizedTest(name = "split.onError {0}, onError {1}")
	@MethodSource("effectsOfALostRequest")
	void theNextRequestsAndTheNextEntryFollowTheirOnErrorWhenAPostWasOpenAtTheCrash(String ofTheSplit, String ofTheNode,
			List<List<Integer>> laterRequests, RequestCounts requests, String report) {
		StopPoint secondRequest = holdTheRequest(2);
		engine.start(aRun("POST", ofTheSplit, ", \"onError\": \"" + ofTheNode + "\""));
		secondRequest.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			boolean continues = ofTheNode.equals("continue");
			assertEquals(continues ? RunEndState.COMPLETED : RunEndState.FAILED, end.state());
			List<ReportedError> errors = continues ? end.acceptedErrors() : end.errors();
			assertEquals(List.of("createTickets_1 request-lost 1"), textsOf(errors));
			String message = errors.getFirst().message();
			assertTrue(message.contains("external system") && message.contains("possibly"), message);
			assertEquals(laterRequests, ticketsOf(next));
			assertEquals(requests, next.reports().endOf("createTickets_1").requests());
			if (continues) {
				assertTheReport(report);
			}
			else {
				assertEquals(List.of(), reports());
			}
		}
		finally {
			secondRequest.letItGoOn();
		}
	}

	static Stream<Arguments> effectsOfALostRequest() {
		List<List<Integer>> none = List.of();
		List<List<Integer>> theThirdOne = List.of(List.of(5));
		return Stream.of(arguments("stop", "stop", none, new RequestCounts(3, 1, 1), null),
				arguments("continue", "stop", theThirdOne, new RequestCounts(3, 2, 1), null),
				arguments("continue", "continue", theThirdOne, new RequestCounts(3, 2, 1),
						"{ \"ids\": [100, null, 300], \"failed\": [false, true, false] }"),
				arguments("stop", "continue", none, new RequestCounts(3, 1, 1),
						"{ \"ids\": [100, null], \"failed\": [false, true] }"));
	}

	/// The first request got the status code 400 before the crash, and the second one is lost.
	@Test
	void theNodeHasTheErrorOfEachFailedRequestWhenTheFirstOneFailedBeforeTheCrash() {
		answerTheRequestWith(1, badRequest());
		StopPoint secondRequest = holdTheRequest(2);
		engine.start(aRun("POST", "continue", ", \"onError\": \"continue\""));
		secondRequest.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.COMPLETED, end.state());
			assertEquals(List.of("createTickets_1 status-code 0", "createTickets_1 request-lost 1"),
					textsOf(end.acceptedErrors()));
			assertEquals(400, end.acceptedErrors().getFirst().statusCode());
			assertEquals(List.of(List.of(5)), ticketsOf(next));
			assertEquals(new RequestCounts(3, 1, 2), next.reports().endOf("createTickets_1").requests());
			assertTheReport("{ \"ids\": [null, null, 300], \"failed\": [true, true, false] }");
		}
		finally {
			secondRequest.letItGoOn();
		}
	}

	/// The first request needed 2 tries before the crash, and the lost try of the second one counts too.
	@Test
	void theNodeCountsTheRepeatsOfBothProcessesWhenAnEarlierRequestHadARepeat() {
		engine.externalSystem()
			.stubFor(any(urlPathEqualTo(TICKETS_PATH)).inScenario("the first request")
				.whenScenarioStateIs(Scenario.STARTED)
				.willSetStateTo("repeated")
				.willReturn(serviceUnavailable()));
		StopPoint secondRequest = holdTheRequest(3);
		engine.start(aRun("POST", "stop", RETRY));
		secondRequest.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of(List.of(3, 4), List.of(5)), ticketsOf(next));
			assertEquals(2, next.reports().endOf("createTickets_1").repeats(), "the repeats");
		}
		finally {
			secondRequest.letItGoOn();
		}
	}

	/// Each element has a value of a script. The script of the next process gives another value.
	@Test
	void theNodeCalculatesNoElementAgainWhenItsListWasOpenAtTheCrash() {
		StopPoint secondRequest = holdTheRequest(2);
		engine.start(WorkflowFixture.withOrder(new Step("createTickets_1"))
			.withVariable("tickets", List.of(1, 2, 3, 4, 5))
			.withNode("createTickets_1", """
					{ "type": "request", "method": "POST", "url": "%s/tickets",
					  "request": { "body": { "tickets": [ { "id": "{#global.tickets.$[*]}", "key": %s } ] } },
					  "split": { "list": "$.tickets", "maxItems": 2 }%s }"""
				.formatted(engine.url(), NodeFixture.scriptOf(CODE), RETRY))
			.jobMessage());
		secondRequest.awaitTheThread();
		assertEquals(valueOf("[ { \"id\": 1, \"key\": \"first\" }, { \"id\": 2, \"key\": \"first\" } ]"),
				ticketsOf(engine).getFirst(), "the first request");

		FakeRunScriptEngine ofTheNextProcess = FakeRunScriptEngine.returning("\"second\"");
		try (EngineWithAWorkingFile next = engine.nextProcess(copyOf(dataDirectory), ofTheNextProcess)) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of(), ofTheNextProcess.runs(), "the scripts of the next process");
			assertEquals(List.of(valueOf("[ { \"id\": 3, \"key\": \"first\" }, { \"id\": 4, \"key\": \"first\" } ]"),
					valueOf("[ { \"id\": 5, \"key\": \"first\" } ]")), ticketsOf(next));
		}
		finally {
			secondRequest.letItGoOn();
		}
	}

	/// Round 0 sent its 3 requests, and round 1 has its second one open.
	@Test
	void theNodeContinuesInItsRoundWhenItsListWasOpenInALoop() {
		StopPoint fifthRequest = holdTheRequest(5);
		engine.start(WorkflowFixture
			.withOrder(new Loop("loop_1", List.of(new Step("createTickets_1"))), new Step("sendReport_1"))
			.withVariable("lists", valueOf("[ [1, 2, 3, 4, 5], [1, 2, 3, 4, 5] ]"))
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"{#global.lists}\" }")
			.withNode("createTickets_1", createTickets("POST", "{#loop_1.item}", "stop", RETRY))
			.withNode("sendReport_1", reportOf("{#createTickets_1[*][*]"))
			.jobMessage());
		fifthRequest.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(COMPLETED, next.continueToTheEnd());

			assertEquals(List.of(List.of(3, 4), List.of(5)), ticketsOf(next));
			assertTheReport("""
					{ "ids": [[100, 200, 300], [100, 200, 300]],
					  "failed": [[false, false, false], [false, false, false]] }""");
		}
		finally {
			fifthRequest.letItGoOn();
		}
	}

	private JobMessage aRun(String method, String onErrorOfTheSplit, String fields) {
		return WorkflowFixture.withOrder(new Step("createTickets_1"), new Step("sendReport_1"))
			.withVariable("tickets", List.of(1, 2, 3, 4, 5))
			.withNode("createTickets_1", createTickets(method, "{#global.tickets}", onErrorOfTheSplit, fields))
			.withNode("sendReport_1", reportOf("{#createTickets_1[*]"))
			.jobMessage();
	}

	private String createTickets(String method, String list, String onErrorOfTheSplit, String fields) {
		return """
				{ "type": "request", "method": "%s", "url": "%s/tickets", "request": { "body": { "tickets": "%s" } },
				  "split": { "list": "$.tickets", "maxItems": 2, "onError": "%s" }%s }"""
			.formatted(method, engine.url(), list, onErrorOfTheSplit, fields);
	}

	private String reportOf(String requests) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/reports",
				  "request": { "body": { "ids": "%s.rs.body.$.id}", "failed": "%s.failed}" } } }"""
			.formatted(engine.url(), requests, requests);
	}

	private void answerTheRequestWith(int firstTicket, ResponseDefinitionBuilder answer) {
		engine.externalSystem()
			.stubFor(any(urlPathEqualTo(TICKETS_PATH))
				.withRequestBody(matchingJsonPath("$.tickets[0]", equalTo(String.valueOf(firstTicket))))
				.willReturn(answer));
	}

	/// Holds the request with this number of the first process, which counts from 1.
	private StopPoint holdTheRequest(int number) {
		StopPoint held = new StopPoint();
		engine.duringTheRequestTo(TICKETS_PATH, () -> {
			if (engine.requests().size() == number) {
				held.run();
			}
		});
		return held;
	}

	/// The tickets in each request of the process, in the order of arrival.
	private List<Object> ticketsOf(EngineWithAWorkingFile process) {
		List<Object> ofEachProcess = SplitFixture.ticketsIn(engine.externalSystem());
		int earlier = process == engine ? 0 : requestsWithTickets(engine);
		return ofEachProcess.subList(earlier, earlier + requestsWithTickets(process));
	}

	private static int requestsWithTickets(EngineWithAWorkingFile process) {
		return (int) process.requests().stream().filter(request -> request.endsWith(" " + TICKETS_PATH)).count();
	}

	private void assertTheReport(String expected) {
		assertEquals(List.of(valueOf(expected)), reports());
	}

	private List<Object> reports() {
		return engine.externalSystem()
			.findAll(postRequestedFor(urlPathEqualTo("/reports")))
			.stream()
			.map(LoggedRequest::getBodyAsString)
			.<Object>map(body -> valueOf(body))
			.toList();
	}

	private static List<String> textsOf(List<ReportedError> errors) {
		return errors.stream().map(error -> error.alias() + " " + error.code() + " " + error.request()).toList();
	}

	private EngineWithAWorkingFile afterACrash() {
		return engine.nextProcess(copyOf(dataDirectory), FakeRunScriptEngine.returning("\"second\""));
	}

	private Path copyOf(Path files) {
		return WorkingFileCopy.of(files, copies).directory();
	}

}
