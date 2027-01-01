package io.opencelium.execution.engine.flow;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fixture.EngineWithAWorkingFile;
import io.opencelium.execution.testsupport.fixture.NodeFixture;
import io.opencelium.execution.testsupport.fixture.StopPoint;
import io.opencelium.execution.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.execution.testsupport.assertion.ReportedErrorAssertions.assertErrors;
import static io.opencelium.execution.testsupport.fixture.SealedJobMessages.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The next process walks through the order of the workflow again. It must skip exactly the entries that ended before the
/// crash, also in the branches of a Parallel. The external system gives a fixed ID for each path.
@Timeout(120)
class FlowContinuationTest {

	/// The code of each script of these tests.
	private static final String CODE = "return true;";

	@TempDir
	private Path dataDirectory;

	@TempDir
	private Path copies;

	private final FakeRunScriptEngine scripts = FakeRunScriptEngine.returning("true");

	private EngineWithAWorkingFile engine;

	@BeforeEach
	void startTheEngine() {
		engine = new EngineWithAWorkingFile(dataDirectory, scripts);
		engine.externalSystem().stubFor(any(anyUrl()).willReturn(okJson("{}")));
		answer("/tickets", "{ \"id\": 7, \"state\": \"open\" }");
		answer("/objects", "{ \"id\": 41 }");
		answer("/users", "{ \"id\": 42 }");
		answer("/teams", "{ \"id\": 43 }");
		answer("/members", "{ \"id\": 44 }");
	}

	@AfterEach
	void stopTheEngine() {
		if (engine != null) {
			engine.close();
		}
	}

	/// The last request has a value of each part of the workflow, so a skipped node must not lose its value.
	@Test
	void theRunHasTheSameStatesAndTheSameLastRequestWhenTheProcessCrashesAfterAnyWrite() {
		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Step("getTickets_1"),
					new If("if_1", List.of(new Step("getCI_1")), List.of(new Step("skipTicket_1"))),
					new Parallel("parallel_1",
							List.of(List.of(new Step("getUser_1")),
									List.of(new Step("getTeam_1"), new Step("getMember_1")))),
					new Step("sendReport_1"))
			.withNode("getTickets_1", getOf("/tickets"))
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": \"{#getTickets_1.rs.body.$.state} == 'open'\" }")
			.withNode("getCI_1", getWith("/objects", "ticket", "{#getTickets_1.rs.body.$.id}"))
			.withNode("skipTicket_1", getOf("/skipped"))
			.withNode("getUser_1", getOf("/users"))
			.withNode("getTeam_1", getOf("/teams"))
			.withNode("getMember_1", getWith("/members", "team", "{#getTeam_1.rs.body.$.id}"))
			.withNode("sendReport_1", getWith("/held", "ids",
					"{#getTickets_1.rs.body.$.id}-{#getCI_1.rs.body.$.id}-{#getUser_1.rs.body.$.id}-"
							+ "{#getMember_1.rs.body.$.id}"))
			.jobMessage());
		Set<String> statesBeforeTheEnd = Set.of(
				"run-started getTickets_1 if_1 getCI_1 skipTicket_1 parallel_1 getUser_1 getTeam_1 getMember_1 sendReport_1",
				"node-started getTickets_1", "node-ended getTickets_1 done 200", "node-started if_1",
				"node-ended if_1 done null then", "node-started getCI_1", "node-ended getCI_1 done 200",
				"node-started parallel_1", "node-ended parallel_1 done null", "node-started getUser_1",
				"node-ended getUser_1 done 200", "node-started getTeam_1", "node-ended getTeam_1 done 200",
				"node-started getMember_1", "node-ended getMember_1 done 200", "node-started sendReport_1");
		assertEquals(statesBeforeTheEnd, Set.copyOf(engine.reports().steps()), "the states before the crash");
		List<WorkingFileCopy> crashes = WorkingFileCopy.of(dataDirectory, copies)
			.afterEachWrite(copies)
			.stream()
			.filter(crash -> !crash.entriesOf(RUN).isEmpty())
			.toList();

		List<Set<String>> requests = new ArrayList<>();
		for (WorkingFileCopy crash : crashes) {
			String place = "the crash after write " + (requests.size() + 1) + " of " + crashes.size();
			engine.externalSystem().resetRequests();
			try (EngineWithAWorkingFile next = engine.nextProcess(crash.directory())) {
				assertEquals(new RunEndReport(RUN, RunEndState.COMPLETED, List.of(), List.of()), next.continueToTheEnd(),
						place);

				Set<String> states = new HashSet<>(next.reports().steps());
				assertTrue(states.remove("node-ended sendReport_1 done 200"), place);
				assertEquals(statesBeforeTheEnd, states, place);
				List<LoggedRequest> last = engine.externalSystem().findAll(getRequestedFor(urlPathEqualTo("/held")));
				assertEquals(List.of("7-41-42-44"),
						last.stream().map(request -> request.queryParameter("ids").firstValue()).toList(), place);
				assertEquals(next.requests().size(), Set.copyOf(next.requests()).size(),
						place + ": a request went out 2 times");
				requests.add(new HashSet<>(next.requests()));
			}
		}

		assertEquals(6, requests.getFirst().size(), "the requests without a finished node");
		assertEquals(Set.of("GET /held?ids=7-41-42-44"), requests.getLast(), "the requests after the last finished node");
		for (int later = 1; later < requests.size(); later++) {
			assertTrue(requests.get(later - 1).containsAll(requests.get(later)),
					"a later crash adds the requests " + requests.get(later) + " after " + requests.get(later - 1));
		}
	}

	@Test
	void theFlowStartsOnlyTheOpenNodeAndTheNextEntryWhenTheOtherBranchEndedBeforeTheCrash() {
		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Parallel("parallel_1",
					List.of(List.of(new Step("getCI_1"), new Step("getUser_1")), List.of(new Step("getTeam_1")))),
					new Step("sendReport_1"))
			.withNode("getCI_1", getOf("/held"))
			.withNode("getUser_1", getOf("/users"))
			.withNode("getTeam_1", getOf("/teams"))
			.withNode("sendReport_1", getOf("/reports"))
			.jobMessage());
		engine.awaitTheStep("node-ended getTeam_1 done 200");

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(List.of("GET /held", "GET /users", "GET /reports"), next.requests());
		}
	}

	/// Core adds the numbers of the rounds and of the executions, so each of these reports must come exactly 1 time.
	@Test
	void theFlowExecutesNoRoundAgainAndGivesEachStateOfTheLoop1TimeWhenTheLoopEndedBeforeTheCrash() {
		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Loop("loop_1", List.of(new Step("getCI_1"))), new Step("sendReport_1"))
			.withVariable("tickets", List.of(7, 8, 9))
			.withNode("loop_1", "{ \"type\": \"loop\", \"items\": \"{#global.tickets}\" }")
			.withNode("getCI_1", getWith("/objects", "ticket", "{#loop_1.item}"))
			.withNode("sendReport_1", getOf("/held"))
			.jobMessage());
		List<String> states = List.of("loop-has-rounds loop_1 3", "node-ended getCI_1 done 200 loop_1[0]",
				"node-ended getCI_1 done 200 loop_1[1]", "node-ended getCI_1 done 200 loop_1[2]",
				"node-ended loop_1 done null", "node-started getCI_1 loop_1[0]", "node-started getCI_1 loop_1[1]",
				"node-started getCI_1 loop_1[2]", "node-started loop_1", "round-ended loop_1 loop_1[0]",
				"round-ended loop_1 loop_1[1]", "round-ended loop_1 loop_1[2]",
				"run-started loop_1 getCI_1 sendReport_1");
		assertEquals(states, statesWithoutTheReport(engine), "the states before the crash");

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());

			assertEquals(List.of("GET /held"), next.requests());
			assertEquals(states, statesWithoutTheReport(next));
		}
	}

	@Test
	void theFlowRunsNoFinishedConditionAndNoFinishedScriptAgainWhenTheyEndedBeforeTheCrash() {
		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Script("script_1"), new If("if_1", List.of(new Step("getCI_1")), List.of()))
			.withNode("script_1", "{ \"type\": \"script\", \"code\": \"" + CODE + "\" }")
			.withNode("if_1", "{ \"type\": \"if\", \"condition\": " + NodeFixture.scriptOf(CODE) + " }")
			.withNode("getCI_1", getOf("/held"))
			.jobMessage());
		assertEquals(2, scripts.runs().size(), "the scripts before the crash");

		try (EngineWithAWorkingFile next = afterACrash()) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());
			assertEquals(2, scripts.runs().size(), "the scripts of both processes");
			assertEquals(List.of("GET /held"), next.requests());
		}
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "script_1, a script node", "if_1, a condition" })
	void theFlowRunsTheOpenScriptAgainWhenTheProcessCrashedDuringIt(String alias) {
		StopPoint open = scripts.holdOpen(CODE);
		boolean isACondition = alias.startsWith("if");
		WorkflowFixture workflow = WorkflowFixture
			.withOrder(new Step("getTickets_1"), isACondition
					? new If(alias, List.of(new Step("sendReport_1")), List.of()) : new Script(alias),
					new Step("closeTicket_1"))
			.withNode("getTickets_1", getOf("/tickets"))
			.withNode("closeTicket_1", getOf("/closed"))
			.withNode(alias, isACondition ? "{ \"type\": \"if\", \"condition\": " + NodeFixture.scriptOf(CODE) + " }"
					: "{ \"type\": \"script\", \"code\": \"" + CODE + "\" }");
		if (isACondition) {
			workflow.withNode("sendReport_1", getOf("/reports"));
		}
		engine.start(workflow.jobMessage());
		open.awaitTheThread();

		FakeRunScriptEngine ofTheNextProcess = FakeRunScriptEngine.returning("true");
		try (EngineWithAWorkingFile next = engine.nextProcess(copyOfTheFiles(), ofTheNextProcess)) {
			assertEquals(RunEndState.COMPLETED, next.continueToTheEnd().state());

			assertEquals(1, ofTheNextProcess.runs().size(), "the scripts of the next process");
			assertEquals(isACondition ? List.of("GET /reports", "GET /closed") : List.of("GET /closed"), next.requests());
		}
		finally {
			open.letItGoOn();
		}
	}

	/// The run is in the stop procedure at the crash, so a request that would go out again has no use.
	@Test
	void theRunFailsWithOnlyTheErrorOfTheNodeAndSendsNothingWhenANodeFailedBesideAnOpenGetBeforeTheCrash() {
		engine.externalSystem().stubFor(get(urlPathEqualTo("/teams")).willReturn(notFound()));
		engine.startUntilTheHeldRequest(aFailingNodeBeside(getOf("/held")));
		engine.awaitTheStep("node-ended getTeam_1 failed 404");

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "getTeam_1 /draft/nodes/getTeam_1 status-code");
			assertEquals(List.of("node-ended getCI_1 stopped null"),
					next.reports().steps().stream().filter(step -> step.startsWith("node-ended getCI_1 ")).toList());
			assertEquals(List.of(), next.requests());
		}
	}

	@Test
	void theRunFailsWithBothErrorsAndSendsNothingWhenANodeFailedBesideAnOpenPostBeforeTheCrash() {
		engine.externalSystem().stubFor(get(urlPathEqualTo("/teams")).willReturn(notFound()));
		engine.startUntilTheHeldRequest(aFailingNodeBeside(
				"{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + engine.url() + "/held\" }"));
		engine.awaitTheStep("node-ended getTeam_1 failed 404");

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "getTeam_1 /draft/nodes/getTeam_1 status-code",
					"getCI_1 /draft/nodes/getCI_1 request-lost");
			assertEquals(List.of(), next.requests());
		}
	}

	/// 2 tries remain, but the run is in the stop procedure.
	@Test
	void theRunFailsWithBothErrorsAndSendsNoNextTryWhenANodeFailedBesideAnOpenPostWithARepeatBeforeTheCrash() {
		engine.externalSystem().stubFor(get(urlPathEqualTo("/teams")).willReturn(notFound()));
		engine.startUntilTheHeldRequest(aFailingNodeBeside("""
				{ "type": "request", "method": "POST", "url": "%s/held",
				  "retry": { "maxAttempts": 3, "delaySeconds": 1 } }""".formatted(engine.url())));
		engine.awaitTheStep("node-ended getTeam_1 failed 404");

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "getTeam_1 /draft/nodes/getTeam_1 status-code",
					"getCI_1 /draft/nodes/getCI_1 request-lost");
			assertEquals(List.of(), next.requests());
		}
	}

	/// The error of the node with `onError` does not stop the run, so it is no reason of the failed run.
	@Test
	void theRunFailsWithOnlyTheErrorOfTheOtherNodeAndSendsNothingWhenAPostWithAContinueWasOpenBesideIt() {
		engine.externalSystem().stubFor(get(urlPathEqualTo("/teams")).willReturn(notFound()));
		engine.startUntilTheHeldRequest(aFailingNodeBeside(aPostWithAContinue()));
		engine.awaitTheStep("node-ended getTeam_1 failed 404");

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.FAILED, end.state());
			assertErrors(end.errors(), "getTeam_1 /draft/nodes/getTeam_1 status-code");
			assertErrors(end.acceptedErrors(), "getCI_1 /draft/nodes/getCI_1 request-lost");
			assertEquals(List.of("node-ended getCI_1 failed null"),
					next.reports().steps().stream().filter(step -> step.startsWith("node-ended getCI_1 ")).toList());
			assertEquals(List.of(), next.requests());
		}
	}

	/// `getUser_1` is the next entry of the branch. The other branch has an open `GET`, which goes out again.
	@Test
	void theNextEntryOfTheBranchStartsWhenItsPostWithAContinueWasOpenBesideAnOpenGet() {
		StopPoint otherBranch = new StopPoint();
		engine.duringTheRequestTo("/teams", otherBranch);
		engine.startUntilTheHeldRequest(WorkflowFixture
			.withOrder(new Parallel("parallel_1",
					List.of(List.of(new Step("getCI_1"), new Step("getUser_1")), List.of(new Step("getTeam_1")))),
					new Step("sendReport_1"))
			.withNode("getCI_1", aPostWithAContinue())
			.withNode("getUser_1", getOf("/users"))
			.withNode("getTeam_1", getOf("/teams"))
			.withNode("sendReport_1", getWith("/reports", "ids", "{#getUser_1.rs.body.$.id}-{#getTeam_1.rs.body.$.id}"))
			.jobMessage());
		otherBranch.awaitTheThread();

		try (EngineWithAWorkingFile next = afterACrash()) {
			RunEndReport end = next.continueToTheEnd();

			assertEquals(RunEndState.COMPLETED, end.state());
			assertEquals(List.of(), end.errors());
			assertErrors(end.acceptedErrors(), "getCI_1 /draft/nodes/getCI_1 request-lost");
			assertEquals(List.of("GET /reports?ids=42-43", "GET /teams", "GET /users"),
					next.requests().stream().sorted().toList());
		}
		finally {
			otherBranch.letItGoOn();
		}
	}

	private static List<String> statesWithoutTheReport(EngineWithAWorkingFile process) {
		return process.reports()
			.steps()
			.stream()
			.filter(step -> !step.startsWith("node-started sendReport_1") && !step.startsWith("node-ended sendReport_1"))
			.sorted()
			.toList();
	}

	private JobMessage aFailingNodeBeside(String openNode) {
		return WorkflowFixture
			.withOrder(new Parallel("parallel_1", List.of(List.of(new Step("getCI_1")), List.of(new Step("getTeam_1")))),
					new Step("sendReport_1"))
			.withNode("getCI_1", openNode)
			.withNode("getTeam_1", getOf("/teams"))
			.withNode("sendReport_1", getOf("/reports"))
			.jobMessage();
	}

	private String aPostWithAContinue() {
		return """
				{ "type": "request", "method": "POST", "url": "%s/held", "onError": "continue" }""".formatted(engine.url());
	}

	private void answer(String path, String body) {
		engine.externalSystem().stubFor(get(urlPathEqualTo(path)).willReturn(okJson(body)));
	}

	private String getOf(String path) {
		return NodeFixture.getOf(engine.url() + path);
	}

	private String getWith(String path, String parameter, String value) {
		return """
				{ "type": "request", "method": "GET", "url": "%s%s", "request": { "query": { "%s": "%s" } } }"""
			.formatted(engine.url(), path, parameter, value);
	}

	private EngineWithAWorkingFile afterACrash() {
		return engine.nextProcess(copyOfTheFiles());
	}

	private Path copyOfTheFiles() {
		return WorkingFileCopy.of(dataDirectory, copies).directory();
	}

}
