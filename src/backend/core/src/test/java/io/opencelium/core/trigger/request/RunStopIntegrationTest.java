package io.opencelium.core.trigger.request;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The owner of a workflow stops a run of it with {@code POST /api/runs/{run}/stop}. The workflow has the 3 {@code request}
 * nodes {@code getTickets_1}, {@code createCI_1} and {@code notify_1} in sequence, if a test does not say another one.
 * <ul>
 * <li>The response has the status code 202 and the run record with the username of the sender and the time of the stop. The
 * run can still wait or be open then.</li>
 * <li>An open request comes to its end, and the external system gets no request after it: not of the next node, and not for
 * the next page of a list. Then the run record shows {@code stopped}. It also shows an error that comes after the
 * stop.</li>
 * <li>A run that waits after its turn is stopped without a start.</li>
 * <li>When the stop prevents nothing, the run record shows the usual end of the run and the stop.</li>
 * <li>A second stop gives the same response, and the first sender stays. A stop after the end of the run gives the status
 * code 409 and {@code run-ended}.</li>
 * <li>When the database cannot keep the stop, the sender gets the status code 500 and {@code stop-failed}. The run record
 * then has no stop, and the engine gets none.</li>
 * </ul>
 * The run starts at 02:00:00, and the stop comes at 02:00:03. The external system answers a held request at 02:00:05. The
 * clock of the application moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunStopIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final String STOP = "2030-01-02T02:00:03Z";

	private static final String LATER = "2030-01-02T02:00:05Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	/** The external system is in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private static final Duration LONGEST_WAY_OF_A_STOP = Duration.ofSeconds(5);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static final String SEARCH = "/rest/api/3/search";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunStopIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	RecordedJobMessages jobMessages;

	/** The run records, as the engine reports to them. */
	@Autowired
	RunReports reports;

	private LoggedInUser owner;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheFakes() {
		CLOCK.set(Instant.parse(START));
		jobMessages.reset();
		external.release();
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711, "title": "Printer" }""")));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "id": 9001 }""").withStatus(201)));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void stopLetsTheOpenRequestEndAndSendsNoLaterRequestWhenARequestIsOpen() {
		external.holdAnswersTo(TICKETS);
		String run = start(aSequence());
		awaitTheRequests(1, TICKETS);

		MvcTestResult stop = stopAtTheTimeOfTheStop(run);

		assertThat(stop).hasStatus(HttpStatus.ACCEPTED).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(WorkflowRequests.fieldsOf(stop)).as("the run record of the stop")
			.containsEntry("run", run)
			.containsEntry("endedAt", null)
			.containsEntry("stop", theStopOfTheOwner());
		assertThat(WorkflowRequests.fieldsOf(stop).get("state")).as("the state at the stop").isIn("waiting", "running");
		awaitTheStopInTheEngine(run);
		assertStaysRunning(run);
		Map<String, Object> stopped = endAfterTheAnswer(run);
		assertThat(stopped).as("the run record").containsEntry("state", "stopped")
			.containsEntry("startedAt", START)
			.containsEntry("endedAt", LATER)
			.containsEntry("stop", theStopOfTheOwner())
			.containsEntry("errors", List.of())
			.containsEntry("nodes", Map.of("getTickets_1", node("done", 200), "createCI_1", NOT_STARTED, "notify_1",
					NOT_STARTED));
		assertThat(requests()).as("the requests to the external system").containsExactly("GET " + TICKETS);
	}

	/** The first page has 2 of the 5 issues. */
	@Test
	void stopGivesAStoppedNodeAndNoNextPageWhenTheRequestForAPageIsOpen() {
		external.server().stubFor(get(urlPathEqualTo(SEARCH)).withQueryParam("startAt", equalTo("0"))
			.willReturn(okJson("""
					{ "total": 5, "issues": [ { "id": 1 }, { "id": 2 } ] }""")));
		external.holdAnswersTo(SEARCH);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("searchIssues_1", """
				{ "type": "operation", "connector": "%s", "operation": "searchIssues", "method": "GET",
				  "url": "{url}/rest/api/3/search" }
				""".formatted(makeAnIssueTracker()));
		nodes.put("notify_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/messages" }
				""");
		String run = start(make(WorkflowFixture.withNodes(nodes)));
		awaitTheRequests(1, SEARCH);

		assertThat(stopAtTheTimeOfTheStop(run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		awaitTheStopInTheEngine(run);
		Map<String, Object> stopped = endAfterTheAnswer(run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped")
			.containsEntry("stop", theStopOfTheOwner())
			.containsEntry("errors", List.of())
			.containsEntry("nodes", Map.of("searchIssues_1", node("stopped", 200), "notify_1", NOT_STARTED));
		assertThat(requests()).as("the requests to the external system").hasSize(1);
	}

	@Test
	void readGivesStoppedWithTheErrorWhenTheOpenRequestGets404AfterTheStop() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(aResponse().withStatus(404)));
		external.holdAnswersTo(TICKETS);
		String run = start(aSequence());
		awaitTheRequests(1, TICKETS);

		assertThat(stopAtTheTimeOfTheStop(run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		awaitTheStopInTheEngine(run);
		Map<String, Object> stopped = endAfterTheAnswer(run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped")
			.containsEntry("nodes", Map.of("getTickets_1", node("failed", 404), "createCI_1", NOT_STARTED, "notify_1",
					NOT_STARTED));
		assertThat(singleErrorOf(stopped)).containsEntry("alias", "getTickets_1").containsEntry("code", "status-code");
	}

	@Test
	void readGivesCompletedWithTheStopWhenTheStopComesDuringTheRequestOfTheLastNode() {
		external.holdAnswersTo(MESSAGES);
		String run = start(aSequence());
		awaitTheRequests(1, MESSAGES);

		assertThat(stopAtTheTimeOfTheStop(run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		awaitTheStopInTheEngine(run);
		Map<String, Object> completed = endAfterTheAnswer(run);

		assertThat(completed).as("the run record").containsEntry("state", "completed")
			.containsEntry("endedAt", LATER)
			.containsEntry("stop", theStopOfTheOwner())
			.containsEntry("errors", List.of());
	}

	@Test
	void stopLeavesTheOtherRunAsItIsWhenAWorkflowHas2OpenRuns() {
		external.holdAnswersTo(TICKETS);
		String workflow = aSequence();
		String first = start(workflow);
		String second = start(workflow);
		awaitTheRequests(2, TICKETS);

		assertThat(stopAtTheTimeOfTheStop(first)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		awaitTheStopInTheEngine(first);
		Map<String, Object> stopped = endAfterTheAnswer(first);

		assertThat(stopped).as("the first run").containsEntry("state", "stopped");
		assertThat(RunRequests.awaitTheEnd(mvc, second)).as("the second run").containsEntry("state", "completed")
			.containsEntry("stop", null);
		awaitTheRequests(1, OBJECTS);
	}

	/** The engine cannot open these bytes, and they name no run. So the run waits. The default admin stops it too. */
	@Test
	void stopGivesTheSameResponseAndKeepsTheFirstSenderWhenAnotherUserStopsTheWaitingRunToo() {
		jobMessages.changeEach(_ -> new byte[0]);
		String run = start(aSequence());

		MvcTestResult first = stopAtTheTimeOfTheStop(run);
		CLOCK.set(Instant.parse(LATER));
		MvcTestResult second = RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);

		assertThat(first).as("the first stop").hasStatus(HttpStatus.ACCEPTED);
		assertThat(WorkflowRequests.fieldsOf(first)).as("the run record of the first stop")
			.containsEntry("state", "waiting")
			.containsEntry("stop", theStopOfTheOwner());
		assertThat(second).as("the second stop").hasStatus(HttpStatus.ACCEPTED);
		assertThat(WorkflowRequests.fieldsOf(second)).as("the run record of the second stop")
			.isEqualTo(WorkflowRequests.fieldsOf(first));
	}

	/** The test reports the end of the run as the engine does for a run that got its stop before its start. */
	@Test
	void readGivesTheStoppedRunWithoutAStartWhenTheEngineStopsTheWaitingRun() {
		jobMessages.changeEach(_ -> new byte[0]);
		String run = start(aSequence());
		assertThat(stopAtTheTimeOfTheStop(run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);

		CLOCK.set(Instant.parse(LATER));
		reports.runEnded(new RunEndReport(run, RunEndState.STOPPED, List.of(),
				List.of("getTickets_1", "createCI_1", "notify_1")));

		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertThat(stopped).as("the run record").containsEntry("state", "stopped")
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", LATER)
			.containsEntry("stop", theStopOfTheOwner())
			.containsEntry("errors", List.of())
			.containsEntry("nodes",
					Map.of("getTickets_1", NOT_STARTED, "createCI_1", NOT_STARTED, "notify_1", NOT_STARTED));
		LoginRequests.assertProblem(RunRequests.stop(mvc, owner.sessionJwt(), run), HttpStatus.CONFLICT, "run-ended");
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the second stop")
			.isEqualTo(stopped);
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource({ "204, completed", "404, failed" })
	void stopGivesRunEndedAndChangesNothingWhenTheRunEnded(int statusCodeOfTheLastRequest, String state) {
		external.server()
			.stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(statusCodeOfTheLastRequest)));
		String run = start(aSequence());
		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc, run);
		assertThat(ended).as("the run record after its end").containsEntry("state", state);

		MvcTestResult stop = stopAtTheTimeOfTheStop(run);

		LoginRequests.assertProblem(stop, HttpStatus.CONFLICT, "run-ended");
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the stop")
			.isEqualTo(ended)
			.containsEntry("stop", null);
	}

	@Test
	void stopGivesStopFailedWhenTheDatabaseRefusesTheChangeOfTheRunRecord() {
		jobMessages.changeEach(_ -> new byte[0]);
		String run = start(aSequence());

		MvcTestResult stop;
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			stop = stopAtTheTimeOfTheStop(run);
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		LoginRequests.assertProblem(stop, HttpStatus.INTERNAL_SERVER_ERROR, "stop-failed");
		assertThat(jobMessages.stops()).as("the stops that the engine got").doesNotContain(run);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the refused stop")
			.containsEntry("stop", null);
	}

	/** The fields of a node with a response that started at 02:00:00 and ended at 02:00:05. */
	private static Map<String, Object> node(String state, int statusCode) {
		return Map.of("state", state, "startedAt", START, "endedAt", LATER, "statusCode", statusCode);
	}

	private Map<String, Object> theStopOfTheOwner() {
		return Map.of("username", LoginRequests.usernameOf(mongo, owner), "requestedAt", STOP);
	}

	/** The owner stops the run at 02:00:03. */
	private MvcTestResult stopAtTheTimeOfTheStop(String run) {
		CLOCK.set(Instant.parse(STOP));
		return RunRequests.stop(mvc, owner.sessionJwt(), run);
	}

	/** Returns when the engine got the stop, which can come some seconds after the response. */
	private void awaitTheStopInTheEngine(String run) {
		await().atMost(LONGEST_WAY_OF_A_STOP)
			.untilAsserted(() -> assertThat(jobMessages.stops()).as("the stops that the engine got").contains(run));
	}

	/** The external system answers each held request at 02:00:05. Gives the run record after the end of the run. */
	private Map<String, Object> endAfterTheAnswer(String run) {
		CLOCK.set(Instant.parse(LATER));
		external.release();
		return RunRequests.awaitTheEnd(mvc, run);
	}

	/** The run record shows an open run for 1 second, so the stop does not end the open request. */
	private void assertStaysRunning(String run) {
		await().during(Duration.ofSeconds(1))
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record")
				.containsEntry("state", "running")
				.containsEntry("endedAt", null)
				.containsEntry("stop", theStopOfTheOwner()));
	}

	private static void awaitTheRequests(int number, String path) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(number, anyRequestedFor(urlPathEqualTo(path))));
	}

	/** @return the method and the path of each request to the external system */
	private static List<String> requests() {
		return external.server()
			.getAllServeEvents()
			.stream()
			.map(event -> event.getRequest().getMethod() + " " + event.getRequest().getUrl())
			.toList();
	}

	/** Makes the workflow with the 3 nodes in sequence, and gives its key. */
	private String aSequence() {
		return make(WorkflowFixture.withASequence());
	}

	/**
	 * Makes the workflow for the owner with a workflow name of its own, and gives its key. Each URL with the host
	 * {@code api.example.com} gets the address of the external system.
	 */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	/** Makes a connector of the owner whose operation {@code searchIssues} gives a list in pages, and gives its key. */
	private String makeAnIssueTracker() {
		String invoker = InvokerChanges.upload(mvc, owner, "issue-tracker.xml", InvokerFiles.paginationExample());
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Tracker", invoker, Map.of("url", external.url())).toString()));
	}

	/** The owner starts the workflow. Gives the run ID after the engine got the job message of the run. */
	private String start(String workflow) {
		String run = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
		jobMessages.awaitTheOneOf(run);
		return run;
	}

	/** Puts the record of the job messages and of the stops between core and the transport of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
