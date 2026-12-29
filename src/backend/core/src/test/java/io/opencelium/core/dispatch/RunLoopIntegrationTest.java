package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

@MongoIntegrationTest
@AutoConfigureMockMvc
class RunLoopIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final Map<String, Object> DONE_REQUEST = Map.of("state", "done", "startedAt", START, "endedAt", START,
			"statusCode", 200);

	private static final String TICKETS = "/tickets";

	private static final String MESSAGES = "/messages";

	private static final String REPORTS = "/reports";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunLoopIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	private final List<String> runs = new ArrayList<>();

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheExternalSystem() {
		external.release();
		external.server().resetAll();
		answerWith("""
				{ "result": [ { "id": 1, "title": "Printer" }, { "id": 2, "title": "Screen" }, { "id": 3, "title": "Mouse" } ] }
				""");
		for (int ticket = 1; ticket <= 5; ticket++) {
			external.server().stubFor(post(urlPathEqualTo(objectOf(ticket)))
				.willReturn(okJson("{ \"id\": %d }".formatted(9000 + ticket))));
		}
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(okJson("{}")));
		external.server().stubFor(post(urlPathEqualTo(REPORTS)).willReturn(okJson("{}")));
	}

	/// The run of a failed test can still be open, and the next test must not count its requests.
	@AfterEach
	void awaitTheEndOfEachRun() {
		external.release();
		runs.forEach(run -> RunRequests.awaitTheEnd(mvc, run));
	}

	@Test
	void readGivesTheRoundsAndTheExecutionsAndEachTicketGetsItsRequestsWhenTheListHas3Tickets() {
		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(WorkflowFixture.withALoop()));

		assertThat(completed).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertNodes(completed, Map.of("getTickets_1", DONE_REQUEST, "loop_1", aLoop("done", 3, 3), "createCI_1",
				inTheLoop("done", 3, 0), "notify_1", inTheLoop("done", 3, 0), "sendReport_1", DONE_REQUEST));
		assertTheObject(1, "{ \"title\": \"Printer\", \"round\": 0 }");
		assertTheObject(2, "{ \"title\": \"Screen\", \"round\": 1 }");
		assertTheObject(3, "{ \"title\": \"Mouse\", \"round\": 2 }");
		for (int ticket = 1; ticket <= 3; ticket++) {
			assertARequestTo(MESSAGES, "{ \"ticket\": %d }".formatted(ticket));
		}
		assertARequestTo(REPORTS, "{ \"cis\": [ 9001, 9002, 9003 ] }");
	}

	@Test
	void readGivesTheSumOfTheRoundsAndEachPortGetsItsRequestWhenALoopIsInALoop() {
		external.server().stubFor(get(urlPathEqualTo("/cis")).willReturn(okJson("""
				{ "result": [ { "name": "srv1", "ports": [ "eth0", "eth1" ] }, { "name": "srv2", "ports": [ "eth2" ] } ] }
				""")));
		external.server().stubFor(post(urlPathEqualTo("/ports")).willReturn(okJson("{}")));

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(WorkflowFixture.withALoopInALoop()));

		assertThat(completed).as("the run record").containsEntry("state", "completed");
		assertNodes(completed, Map.of("getCIs_1", DONE_REQUEST, "loop_1", aLoop("done", 2, 2), "loop_2",
				Map.of("state", "done", "startedAt", START, "endedAt", START, "executions", executions(0, 2, 0, 0), "rounds",
						Map.of("total", 3, "ended", 3)),
				"createPort_1", inTheLoop("done", 3, 0)));
		assertARequestTo("/ports", "{ \"ci\": \"srv1\", \"port\": \"eth0\" }");
		assertARequestTo("/ports", "{ \"ci\": \"srv1\", \"port\": \"eth1\" }");
		assertARequestTo("/ports", "{ \"ci\": \"srv2\", \"port\": \"eth2\" }");
	}

	/// The second CI has no list of ports, so its error has only the number of the outer round.
	@Test
	void readGivesTheErrorOfTheInnerListAndThenTheAcceptedErrorOfTheInnerRoundWhenALoopIsInALoop() {
		external.server().stubFor(get(urlPathEqualTo("/cis")).willReturn(okJson("""
				{ "result": [ { "name": "srv1", "ports": [ "eth0", "eth1" ] }, { "name": "srv2" } ] }
				""")));
		external.server().stubFor(post(urlPathEqualTo("/ports")).willReturn(okJson("{}")));
		external.server().stubFor(post(urlPathEqualTo("/ports"))
			.withRequestBody(equalToJson("{ \"ci\": \"srv1\", \"port\": \"eth1\" }"))
			.willReturn(okJson("{ \"error\": \"not-found\" }").withStatus(404)));
		ObjectNode workflow = WorkflowFixture.withALoopInALoop();
		((ObjectNode) workflow.at("/draft/nodes/createPort_1")).put("onError", "continue");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(workflow));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(failed)).as("the errors of the run")
			.extracting(error -> error.get("alias"), error -> error.get("code"), error -> error.get("round"))
			.containsExactly(tuple("loop_2", "missing-value", List.of(1)),
					tuple("createPort_1", "status-code", List.of(0, 1)));
	}

	@Test
	void readGives0RoundsAndNoStartedNodeInTheLoopWhenTheListIsEmpty() {
		answerWith("{ \"result\": [] }");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(WorkflowFixture.withALoop()));

		assertThat(completed).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertNodes(completed, Map.of("getTickets_1", DONE_REQUEST, "loop_1", aLoop("done", 0, 0), "createCI_1",
				NOT_STARTED, "notify_1", NOT_STARTED, "sendReport_1", DONE_REQUEST));
		assertARequestTo(REPORTS, "{ \"cis\": [] }");
	}

	/// The node does not have the field `rounds`, because the engine does not know their number.
	@Test
	void readGivesTheErrorOfTheLoopAndNoStartedNodeInItWhenTheResponseHasNoList() {
		answerWith("{}");
		ObjectNode workflow = WorkflowFixture.withALoop();
		((ObjectNode) workflow.at("/draft/nodes/loop_1")).put("items", "{#getTickets_1.rs.body.$.result}");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(workflow));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(failed)).containsEntry("alias", "loop_1")
			.containsEntry("path", "/draft/nodes/loop_1/items")
			.containsEntry("code", "missing-value");
		assertNodes(failed,
				Map.of("getTickets_1", DONE_REQUEST, "loop_1",
						Map.of("state", "failed", "startedAt", START, "endedAt", START), "createCI_1", NOT_STARTED, "notify_1",
						NOT_STARTED, "sendReport_1", NOT_STARTED));
	}

	@Test
	void readGives1RoundForEachOpenTicketWhenTheScriptOfTheItemsReturnsOnlyTheOpenTickets() {
		answerWith("""
				{ "result": [ { "id": 1, "title": "Printer", "state": "open" },
				              { "id": 2, "title": "Screen", "state": "closed" },
				              { "id": 3, "title": "Mouse", "state": "open" } ] }
				""");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc,
				start(aLoopWithTheScript("return tickets.filter(ticket => ticket.state === 'open');")));

		assertThat(completed).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertNodes(completed, Map.of("getTickets_1", DONE_REQUEST, "loop_1", aLoop("done", 2, 2), "createCI_1",
				inTheLoop("done", 2, 0), "notify_1", inTheLoop("done", 2, 0), "sendReport_1", DONE_REQUEST));
		assertTheObject(1, "{ \"title\": \"Printer\", \"round\": 0 }");
		assertNumberOfRequests(objectOf(2), 0);
		assertTheObject(3, "{ \"title\": \"Mouse\", \"round\": 1 }");
		assertARequestTo(REPORTS, "{ \"cis\": [ 9001, 9003 ] }");
	}

	@Test
	void readGivesWrongResultAtTheLoopAndNoStartedNodeInItWhenTheScriptOfTheItemsReturnsAText() {
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(aLoopWithTheScript("return tickets[0].title;")));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(failed)).containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "loop_1")
			.containsEntry("path", "/draft/nodes/loop_1/items/$oc_script")
			.containsEntry("code", "wrong-result");
		assertThat(failed.toString()).as("the run record").doesNotContain("Printer");
		assertNodes(failed,
				Map.of("getTickets_1", DONE_REQUEST, "loop_1",
						Map.of("state", "failed", "startedAt", START, "endedAt", START), "createCI_1", NOT_STARTED, "notify_1",
						NOT_STARTED, "sendReport_1", NOT_STARTED));
	}

	@Test
	void readGivesTheStoppedLoopAndTheThirdTicketGetsNoRequestWhenTheSecondRequestFails() {
		refuse(2);

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(WorkflowFixture.withALoop()));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(failed)).containsEntry("alias", "createCI_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 404)
			.containsEntry("round", List.of(1));
		assertNodes(failed, Map.of("getTickets_1", DONE_REQUEST, "loop_1", aLoop("stopped", 3, 1), "createCI_1",
				inTheLoop("failed", 1, 1), "notify_1", inTheLoop("done", 1, 0), "sendReport_1", NOT_STARTED));
		assertNumberOfRequests(objectOf(2), 1);
		assertNumberOfRequests(objectOf(3), 0);
	}

	/// The object of the second ticket has no ID, so the report has the value `null` for this round.
	@Test
	void readGivesTheCompletedRunAndEachOtherTicketGetsItsRequestsWhenTheFailedRequestHasContinue() {
		refuse(2);
		ObjectNode workflow = WorkflowFixture.withALoop();
		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).put("onError", "continue");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(workflow));

		assertThat(completed).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(completed)).containsEntry("alias", "createCI_1")
			.containsEntry("code", "status-code")
			.containsEntry("round", List.of(1));
		assertNodes(completed, Map.of("getTickets_1", DONE_REQUEST, "loop_1", aLoop("done", 3, 3), "createCI_1",
				inTheLoop("failed", 2, 1), "notify_1", inTheLoop("done", 3, 0), "sendReport_1", DONE_REQUEST));
		assertARequestTo(MESSAGES, "{ \"ticket\": 2 }");
		assertARequestTo(REPORTS, "{ \"cis\": [ 9001, null, 9003 ] }");
	}

	/// The open request ends, but `notify_1` does not start, so no round came to its end.
	@Test
	void readGivesTheStoppedLoopAndNoLaterTicketGetsARequestWhenTheUserStopsTheRunDuringTheFirstRound() {
		external.holdAnswersTo(objectOf(1));
		String run = start(WorkflowFixture.withALoop());
		awaitTheRequestTo(objectOf(1));

		MvcTestResult stop = RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);
		external.release();
		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);

		assertThat(stop).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		assertThat(stopped).as("the run record").containsEntry("state", "stopped").containsEntry("errors", List.of());
		assertNodes(stopped, Map.of("getTickets_1", DONE_REQUEST, "loop_1", aLoop("stopped", 3, 0), "createCI_1",
				inTheLoop("done", 1, 0), "notify_1", NOT_STARTED, "sendReport_1", NOT_STARTED));
		assertNumberOfRequests(objectOf(2), 0);
		assertNumberOfRequests(MESSAGES, 0);
	}

	/// Each node with an execution is running until the end of the LOOP, and it has no end.
	@Test
	void readGivesTheNumberOfTheRoundsAndOfTheExecutionsWhenTheLoopIsOpen() {
		external.holdAnswersTo(objectOf(2));
		String run = start(WorkflowFixture.withALoop());
		awaitTheRequestTo(objectOf(2));

		await().atMost(LONGEST_WAIT).untilAsserted(() -> {
			Map<String, Object> open = RunRequests.readAsTheDefaultAdmin(mvc, run);
			assertThat(open).as("the run record").containsEntry("state", "running");
			assertNodes(open, Map.of("getTickets_1", DONE_REQUEST, "loop_1",
					Map.of("state", "running", "startedAt", START, "rounds", Map.of("total", 3, "ended", 1)), "createCI_1",
					Map.of("state", "running", "startedAt", START, "executions", executions(1, 1, 0, 0)), "notify_1",
					Map.of("state", "running", "startedAt", START, "executions", executions(0, 1, 0, 0)), "sendReport_1",
					NOT_STARTED));
		});
		external.release();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record after the end")
			.containsEntry("state", "completed");
	}

	@Test
	void readGives3RunningRequestsAndTheReportHasTheOrderOfTheListWhenTheConcurrencyIs3() {
		answerWith("""
				{ "result": [ { "id": 1, "title": "Printer" }, { "id": 2, "title": "Screen" }, { "id": 3, "title": "Mouse" },
				              { "id": 4, "title": "Phone" }, { "id": 5, "title": "Cable" } ] }
				""");
		for (int ticket = 1; ticket <= 5; ticket++) {
			external.holdAnswersTo(objectOf(ticket));
		}
		String run = start(aLoopWithTheConcurrency(3));

		for (int ticket = 1; ticket <= 3; ticket++) {
			awaitTheRequestTo(objectOf(ticket));
		}
		awaitTheExecutions(run, executions(3, 0, 0, 0));
		assertNumberOfRequests(objectOf(4), 0);
		external.releaseAnswersTo(objectOf(2));
		awaitTheRequestTo(objectOf(4));
		awaitTheExecutions(run, executions(3, 1, 0, 0));
		assertNumberOfRequests(objectOf(5), 0);
		external.releaseAnswersTo(objectOf(4));
		awaitTheRequestTo(objectOf(5));
		external.release();
		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, run);

		assertThat(completed).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertNodes(completed, Map.of("getTickets_1", DONE_REQUEST, "loop_1", aLoop("done", 5, 5), "createCI_1",
				inTheLoop("done", 5, 0), "notify_1", inTheLoop("done", 5, 0), "sendReport_1", DONE_REQUEST));
		assertTheObject(4, "{ \"title\": \"Phone\", \"round\": 3 }");
		assertTheObject(5, "{ \"title\": \"Cable\", \"round\": 4 }");
		assertARequestTo(REPORTS, "{ \"cis\": [ 9001, 9002, 9003, 9004, 9005 ] }");
	}

	/// The open request of the first ticket ends, but `notify_1` does not start, so no round came to its end.
	@Test
	void readGivesTheEndOfTheOpenRequestAndTheThirdTicketGetsNoRequestWhenTheRequestOfAnotherOpenRoundFails() {
		refuse(2);
		external.holdAnswersTo(objectOf(1));
		external.holdAnswersTo(objectOf(2));
		String run = start(aLoopWithTheConcurrency(2));
		awaitTheRequestTo(objectOf(1));
		awaitTheRequestTo(objectOf(2));

		external.releaseAnswersTo(objectOf(2));
		awaitTheExecutions(run, executions(1, 0, 1, 0));
		external.release();
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(failed)).containsEntry("alias", "createCI_1")
			.containsEntry("code", "status-code")
			.containsEntry("round", List.of(1));
		assertNodes(failed, Map.of("getTickets_1", DONE_REQUEST, "loop_1", aLoop("stopped", 3, 0), "createCI_1",
				inTheLoop("failed", 1, 1), "notify_1", NOT_STARTED, "sendReport_1", NOT_STARTED));
		assertNumberOfRequests(objectOf(3), 0);
		assertNumberOfRequests(MESSAGES, 0);
	}

	private static ObjectNode aLoopWithTheScript(String code) {
		ObjectNode workflow = WorkflowFixture.withALoop();
		((ObjectNode) workflow.at("/draft/nodes/loop_1")).putObject("items")
			.putObject("$oc_script")
			.put("code", code)
			.putObject("inputs")
			.put("tickets", "{#getTickets_1.rs.body.$.result}");
		return workflow;
	}

	private static ObjectNode aLoopWithTheConcurrency(int concurrency) {
		ObjectNode workflow = WorkflowFixture.withALoop();
		((ObjectNode) workflow.at("/draft/nodes/loop_1")).put("concurrency", concurrency);
		return workflow;
	}

	private void awaitTheExecutions(String run, Map<String, Object> ofCreateCi) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("createCI_1"))
				.as("the executions of createCI_1")
				.containsEntry("executions", ofCreateCi));
	}

	private static Map<String, Object> aLoop(String state, int total, int ended) {
		return Map.of("state", state, "startedAt", START, "endedAt", START, "rounds",
				Map.of("total", total, "ended", ended));
	}

	private static Map<String, Object> inTheLoop(String state, int done, int failed) {
		return Map.of("state", state, "startedAt", START, "endedAt", START, "executions",
				executions(0, done, failed, 0));
	}

	private static Map<String, Object> executions(int running, int done, int failed, int stopped) {
		return Map.of("running", running, "done", done, "failed", failed, "stopped", stopped);
	}

	private static void assertNodes(Map<String, Object> run, Map<String, Map<String, Object>> expected) {
		assertThat(nodesOf(run)).as("the nodes of the run").containsExactlyInAnyOrderEntriesOf(expected);
	}

	private static String objectOf(int ticket) {
		return "/objects/" + ticket;
	}

	private static void answerWith(String tickets) {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson(tickets)));
	}

	private static void refuse(int ticket) {
		external.server().stubFor(post(urlPathEqualTo(objectOf(ticket)))
			.willReturn(okJson("{ \"error\": \"not-found\" }").withStatus(404)));
	}

	private static void assertTheObject(int ticket, String body) {
		assertNumberOfRequests(objectOf(ticket), 1);
		assertARequestTo(objectOf(ticket), body);
	}

	private static void assertARequestTo(String path, String body) {
		external.server().verify(1, postRequestedFor(urlPathEqualTo(path)).withRequestBody(equalToJson(body)));
	}

	private static void assertNumberOfRequests(String path, int number) {
		external.server().verify(number, anyRequestedFor(urlPathEqualTo(path)));
	}

	private static void awaitTheRequestTo(String path) {
		await().atMost(LONGEST_WAIT).untilAsserted(() -> assertNumberOfRequests(path, 1));
	}

	private String start(ObjectNode workflow) {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
		MvcTestResult start = RunRequests.start(mvc, sessionJwt, key);
		RunAssertions.assertWaiting(start);
		String run = RunRequests.runOf(start);
		runs.add(run);
		return run;
	}

}
