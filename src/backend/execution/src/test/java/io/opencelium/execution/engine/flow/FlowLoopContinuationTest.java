package io.opencelium.execution.engine.flow;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.engine.SavedRunAnswer.Continue;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// A LOOP is open at the crash. The next process continues its open rounds, and it must execute no finished round and not
/// calculate the list again. Each round gets the object of its ticket and then closes the ticket. The object of ticket 1 has the
/// ID 101, the one of ticket 2 the ID 102, and so on.
@Timeout(180)
class FlowLoopContinuationTest {

	private static final RunEndReport COMPLETED = new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of());

	private static final String CODE = "return tickets;";

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private final FakeRunScriptEngine scripts = FakeRunScriptEngine.returning("[1, 2, 3]");

	private EngineWithAWorkingFile engine;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory, scripts);
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{}")));
		for (int ticket = 1; ticket <= 6; ticket++) {
			answer("/objects/" + ticket, 100 + ticket);
		}
	}

	@AfterEach
	void stopTheEngine() {
		if (engine != null) {
			engine.close();
		}
	}

	/// The first request for the object of ticket 2 fails, so its node waits before a repeat. The report after the LOOP has a value
	/// of each node. The run without a crash gives the states and the report to which the test compares each other run.
	@Test
	void theRunHasTheSameStatesAndTheSameReportWhenTheProcessCrashesAfterAnyWrite() {
		startTheRunWithEachBlock();
		Set<String> statesBeforeTheReport = Set.copyOf(engine.reports().steps());
		List<WorkingFileCopy> crashes = WorkingFileCopy.of(dataDirectory, copies)
			.afterEachWrite(copies)
			.stream()
			.filter(crash -> !crash.entriesOf(RUN).isEmpty())
			.toList();
		assertEquals(COMPLETED, engine.letItEnd());
		assertTheReportWithEachBlock("the run without a crash");

		List<Set<String>> requests = new ArrayList<>();
		for (WorkingFileCopy crash : crashes) {
			String place = "the crash after write " + (requests.size() + 1) + " of " + crashes.size();
			engine.externalSystem().resetRequests();
			try (EngineWithAWorkingFile next = engine.nextProcess(crash.directory())) {
				assertEquals(COMPLETED, next.continueToTheEnd(), place);

				Set<String> states = new HashSet<>(next.reports().steps());
				assertEquals(states.size(), next.reports().steps().size(), place + ": a state came 2 times");
				assertTrue(states.removeAll(Set.of("node-ended getHeld_1 done 200", "node-started sendReport_1",
						"node-ended sendReport_1 done 200")), place);
				assertEquals(statesBeforeTheReport, states, place);
				assertTheReportWithEachBlock(place);
				requests.add(new HashSet<>(next.requests()));
				assertEquals(next.requests().size(), requests.getLast().size(), place + ": a request went out 2 times");
			}
		}

		// 2 objects, 1 owner, 1 skipped ticket, 3 ports, 2 users, 2 teams, the held request and the report.
		assertEquals(13, requests.getFirst().size(), "the requests without a finished node");
		assertEquals(Set.of("GET /held", "POST /reports"), requests.getLast(), "the requests after the LOOP");
		for (int later = 1; later < requests.size(); later++) {
			assertTrue(requests.get(later - 1).containsAll(requests.get(later)),
					"a later crash adds the requests " + requests.get(later) + " after " + requests.get(later - 1));
		}
	}

	@Test
	void theFlowContinuesInTheOpenRoundAndExecutesNoFinishedRoundAgainWhenALoopWasOpenAtTheCrash() {
		StopPoint thirdRound = hold(engine, "/closed/3");
		engine.start(aLoop(List.of(1, 2, 3, 4, 5), 1).jobMessage());
		thirdRound.awaitTheThread();
		assertEquals(List.of("GET /objects/1", "GET /closed/1?ci=101", "GET /objects/2", "GET /closed/2?ci=102",
				"GET /objects/3", "GET /closed/3?ci=103"), engine.requests(), "the requests before the crash");

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(COMPLETED, next.continueToTheEnd());
			assertEquals(List.of("GET /closed/3?ci=103", "GET /objects/4", "GET /closed/4?ci=104", "GET /objects/5",
					"GET /closed/5?ci=105", "POST /reports"), next.requests());
			assertTheReport("{ \"cis\": [101, 102, 103, 104, 105] }");
		}
		finally {
			thirdRound.letItGoOn();
		}
	}

	/// Rounds 0 and 4 are open, and the rounds between them ended.
	@Test
	void theFlowExecutesOnlyTheOpenRoundsWhenLaterRoundsEndedFirst() {
		StopPoint round0 = hold(engine, "/objects/1");
		StopPoint round4 = hold(engine, "/objects/5");
		engine.start(aLoop(List.of(1, 2, 3, 4, 5, 6), 3).jobMessage());
		round0.awaitTheThread();
		round4.awaitTheThread();
		for (int ended : List.of(1, 2, 3, 5)) {
			engine.awaitTheStep("round-ended loop_1 loop_1[" + ended + "]");
		}

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(COMPLETED, next.continueToTheEnd());
			assertEquals(List.of("GET /closed/1?ci=101", "GET /closed/5?ci=105", "GET /objects/1", "GET /objects/5",
					"POST /reports"), next.requests().stream().sorted().toList());
			assertTheReport("{ \"cis\": [101, 102, 103, 104, 105, 106] }");
		}
		finally {
			round0.letItGoOn();
			round4.letItGoOn();
		}
	}

	@Test
	void theFlowOpensAgainOnlyTheNumberOfRoundsOfConcurrencyWhenTheyWereOpenAtTheCrash()
			throws InterruptedException {
		StopPoint first = hold(engine, "/objects/1");
		StopPoint second = hold(engine, "/objects/2");
		engine.start(aLoop(List.of(1, 2, 3, 4, 5, 6), 2).jobMessage());
		first.awaitTheThread();
		second.awaitTheThread();

		StopPoint firstAgain = new StopPoint();
		StopPoint secondAgain = new StopPoint();
		StopPoint third = new StopPoint();
		third.letItGoOn();
		try (EngineWithAWorkingFile next = afterACrash()) {
			AtomicInteger open = new AtomicInteger();
			AtomicInteger most = new AtomicInteger();
			Map<Integer, Runnable> stops = Map.of(1, firstAgain, 2, secondAgain, 3, third);
			for (int ticket = 1; ticket <= 6; ticket++) {
				Runnable stop = stops.getOrDefault(ticket, () -> {
				});
				next.duringTheRequestTo("/objects/" + ticket, () -> {
					most.accumulateAndGet(open.incrementAndGet(), Math::max);
					stop.run();
					open.decrementAndGet();
				});
			}
			next.answerEachSavedRun(new Continue());
			firstAgain.awaitTheThread();
			secondAgain.awaitTheThread();
			assertTrue(RunningCall.start(Executors.callable(third::awaitTheThread)).staysOpenFor(Duration.ofMillis(500)),
					"no third round opens while 2 rounds are open");
			firstAgain.letItGoOn();
			secondAgain.letItGoOn();

			assertEquals(COMPLETED, next.awaitTheEnd());
			assertEquals(2, most.get(), "the largest number of open rounds");
			assertTheReport("{ \"cis\": [101, 102, 103, 104, 105, 106] }");
		}
		finally {
			first.letItGoOn();
			second.letItGoOn();
			firstAgain.letItGoOn();
			secondAgain.letItGoOn();
		}
	}

	/// The script of the next process gives another list, so a second calculation shows in the requests too.
	@Test
	void theFlowKeepsTheListFromBeforeTheCrashWhenAScriptGaveIt() {
		StopPoint secondRound = hold(engine, "/objects/2");
		engine.start(aLoop(List.of(), 1)
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": " + NodeFixture.scriptOf(CODE) + " }")
			.jobMessage());
		secondRound.awaitTheThread();

		FakeRunScriptEngine ofTheNextProcess = FakeRunScriptEngine.returning("[4, 5, 6]");
		try (EngineWithAWorkingFile next = engine.nextProcess(copyOf(dataDirectory), ofTheNextProcess)) {
			assertEquals(COMPLETED, next.continueToTheEnd());
			assertEquals(List.of(), ofTheNextProcess.runs(), "the scripts of the next process");
			assertEquals(List.of("GET /objects/2", "GET /closed/2?ci=102", "GET /objects/3", "GET /closed/3?ci=103",
					"POST /reports"), next.requests());
			assertTheReport("{ \"cis\": [101, 102, 103] }");
		}
		finally {
			secondRound.letItGoOn();
		}
	}

	@Test
	void theFlowExecutesEachRound1TimeWhenTheProcessCrashes2TimesInTheLoop() {
		StopPoint secondRound = hold(engine, "/closed/2");
		engine.start(aLoop(List.of(1, 2, 3, 4), 1).jobMessage());
		secondRound.awaitTheThread();
		Path ofTheSecondProcess = copyOf(dataDirectory);

		try (EngineWithAWorkingFile second = engine.nextProcess(ofTheSecondProcess)) {
			StopPoint fourthRound = hold(second, "/objects/4");
			second.answerEachSavedRun(new Continue());
			fourthRound.awaitTheThread();

			try (EngineWithAWorkingFile third = second.nextProcess(copyOf(ofTheSecondProcess))) {
				assertEquals(COMPLETED, third.continueToTheEnd());
				assertEquals(List.of("GET /closed/2?ci=102", "GET /objects/3", "GET /closed/3?ci=103", "GET /objects/4"),
						second.requests(), "the requests of the second process");
				assertEquals(List.of("GET /objects/4", "GET /closed/4?ci=104", "POST /reports"), third.requests(),
						"the requests of the third process");
				assertTheReport("{ \"cis\": [101, 102, 103, 104] }");
			}
			finally {
				fourthRound.letItGoOn();
			}
		}
		finally {
			secondRound.letItGoOn();
		}
	}

	/// The error names the round of the lost request, and the value of this round is missing in the report.
	@Test
	void theRoundContinuesWithItsNextEntryWhenItsPostWithAContinueWasOpenAtTheCrash() {
		StopPoint secondRound = hold(engine, "/objects/2");
		engine.start(aLoop(List.of(1, 2, 3), 1)
			.withNode("getCI_1", requestOf("POST", "/objects/:ticket", "\"onError\": \"continue\","))
			.withNode("closeTicket_1", requestOf("GET", "/closed/:ticket", ""))
			.jobMessage());
		secondRound.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.COMPLETED, end.state());
			assertErrors(end.acceptedErrors(), "getCI_1 /draft/nodes/getCI_1 request-lost");
			assertEquals(List.of(1), end.acceptedErrors().getFirst().rounds(), "the round of the error");
			assertEquals(List.of("GET /closed/2", "POST /objects/3", "GET /closed/3", "POST /reports"), next.requests());
			assertEquals(List.of("node-ended getCI_1 done 200 loop_1[0]", "node-ended getCI_1 failed null loop_1[1]",
					"node-ended getCI_1 done 200 loop_1[2]"),
					next.reports().steps().stream().filter(step -> step.startsWith("node-ended getCI_1 ")).toList());
			assertTheReport("{ \"cis\": [101, null, 103] }");
		}
		finally {
			secondRound.letItGoOn();
		}
	}

	/// Round 0 has an open `GET`, and round 1 has the lost `POST`. The lost request fails the run, so the `GET` has no use.
	@Test
	void theRunFailsInTheRoundOfTheLostPostAndSendsNothingWhenAnotherRoundHadAnOpenGetAtTheCrash() {
		StopPoint round0 = hold(engine, "/objects/1");
		StopPoint round1 = hold(engine, "/closed/2");
		engine.start(aLoop(List.of(1, 2, 3, 4), 2)
			.withNode("closeTicket_1", requestOf("POST", "/closed/:ticket", ""))
			.jobMessage());
		round0.awaitTheThread();
		round1.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "closeTicket_1 /draft/nodes/closeTicket_1 request-lost");
			assertEquals(List.of(1), end.errors().getFirst().rounds(), "the round of the error");
			assertEquals(List.of("node-ended loop_1 stopped null"),
					next.reports().steps().stream().filter(step -> step.startsWith("node-ended loop_1 ")).toList());
			assertEquals(List.of(), next.requests());
		}
		finally {
			round0.letItGoOn();
			round1.letItGoOn();
		}
	}

	private WorkflowFixture aLoop(List<Integer> tickets, int concurrency) {
		return WorkflowFixture
			.withOrder(new Loop("loop_1", List.of(new Step("getCI_1"), new Step("closeTicket_1"))),
					new Step("sendReport_1"))
			.withVariable("tickets", tickets)
			.withNode("loop_1",
					"{ \"type\": \"loop\", \"items\": \"{#global.tickets}\", \"concurrency\": " + concurrency + " }")
			.withNode("getCI_1", requestOf("GET", "/objects/:ticket", ""))
			.withNode("closeTicket_1", """
					{ "type": "request", "method": "GET", "url": "%s/closed/:ticket",
					  "request": { "path": { "ticket": "{#loop_1.item}" }, "query": { "ci": "{#getCI_1.rs.body.$.id}" } } }"""
				.formatted(engine.url()))
			.withNode("sendReport_1", reportWith("\"cis\": \"{#getCI_1[*].rs.body.$.id}\""));
	}

	/// Returns while the external system holds the request between the LOOP and the report.
	private void startTheRunWithEachBlock() {
		engine.externalSystem()
			.stubFor(get(urlPathEqualTo("/objects/2")).inScenario("the object of ticket 2")
				.whenScenarioStateIs(Scenario.STARTED)
				.willSetStateTo("repeated")
				.willReturn(aResponse().withStatus(503)));
		engine.externalSystem()
			.stubFor(get(urlPathEqualTo("/objects/2")).inScenario("the object of ticket 2")
				.whenScenarioStateIs("repeated")
				.willReturn(okJson("{ \"id\": 102 }")));
		answer("/owners/1", 201);
		answer("/ports/7", 307);
		answer("/ports/8", 308);
		answer("/ports/9", 309);
		answer("/users/1", 401);
		answer("/users/2", 402);
		answer("/teams/1", 501);
		answer("/teams/2", 502);
		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Loop("loop_1",
					List.of(new Step("getCI_1"),
							new If("if_1", List.of(new Step("getOwner_1")), List.of(new Step("skipTicket_1"))),
							new Loop("loop_2", List.of(new Step("getPort_1"))),
							new Parallel("parallel_1",
									List.of(List.of(new Step("getUser_1")), List.of(new Step("getTeam_1")))))),
					new Step("getHeld_1"), new Step("sendReport_1"))
			.withVariable("tickets", valueOf("""
					[ { "id": 1, "state": "open", "ports": [7, 8] }, { "id": 2, "state": "closed", "ports": [9] } ]"""))
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"{#global.tickets}\" }")
			.withNode("getCI_1",
					getOf("/objects/:id", "{#loop_1.item.$.id}", "\"retry\": { \"maxAttempts\": 2, \"delaySeconds\": 1 },"))
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": \"{#loop_1.item.$.state} == 'open'\" }")
			.withNode("getOwner_1", getOf("/owners/:id", "{#loop_1.item.$.id}", ""))
			.withNode("skipTicket_1", getOf("/skipped/:id", "{#loop_1.item.$.id}", ""))
			.withNode("loop_2", "{ \"type\": \"loop\", \"items\": \"{#loop_1.item.$.ports}\" }")
			.withNode("getPort_1", getOf("/ports/:id", "{#loop_2.item}", ""))
			.withNode("getUser_1", getOf("/users/:id", "{#loop_1.item.$.id}", ""))
			.withNode("getTeam_1", getOf("/teams/:id", "{#loop_1.item.$.id}", ""))
			.withNode("getHeld_1", NodeFixture.getOf(engine.url() + EngineWithAWorkingFile.HELD_PATH))
			.withNode("sendReport_1", reportWith("""
					"cis": "{#getCI_1[*].rs.body.$.id}", "owners": "{#getOwner_1[*].rs.body.$.id}",
					"ports": "{#getPort_1[*][*].rs.body.$.id}", "users": "{#getUser_1[*].rs.body.$.id}",
					"teams": "{#getTeam_1[*].rs.body.$.id}\""""))
			.jobMessage());
	}

	private void assertTheReportWithEachBlock(String place) {
		assertEquals(List.of(valueOf("""
				{ "cis": [101, 102], "owners": [201, null], "ports": [[307, 308], [309]], "users": [401, 402],
				  "teams": [501, 502] }""")), reports(), place);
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

	private String requestOf(String method, String path, String fields) {
		return """
				{ "type": "request", "method": "%s", "url": "%s%s", %s
				  "request": { "path": { "ticket": "{#loop_1.item}" } } }""".formatted(method, engine.url(), path, fields);
	}

	private String getOf(String path, String id, String fields) {
		return """
				{ "type": "request", "method": "GET", "url": "%s%s", %s "request": { "path": { "id": "%s" } } }"""
			.formatted(engine.url(), path, fields, id);
	}

	private String reportWith(String fields) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/reports", "request": { "body": { %s } } }"""
			.formatted(engine.url(), fields);
	}

	private void answer(String path, int id) {
		engine.externalSystem().stubFor(any(urlPathEqualTo(path)).willReturn(okJson("{ \"id\": " + id + " }")));
	}

	private static StopPoint hold(EngineWithAWorkingFile process, String path) {
		StopPoint held = new StopPoint();
		process.duringTheRequestTo(path, held);
		return held;
	}

	private EngineWithAWorkingFile afterACrash() {
		return engine.nextProcess(copyOf(dataDirectory));
	}

	private Path copyOf(Path files) {
		return WorkingFileCopy.of(files, copies).directory();
	}

}
