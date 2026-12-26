package io.opencelium.core.dispatch;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * A run follows the branch of an IF, and it executes the branches of a Parallel at the same time. The workflow is the one
 * of {@link WorkflowFixture#withAnIfAndAParallel()}.
 * <ul>
 * <li>The run record shows the branch of the IF: {@code then} or {@code else}. The nodes of the other branch show
 * {@code not-started}, and the external system gets no request of them.</li>
 * <li>A condition with a text as its result fails the run with {@code wrong-result} at the IF.</li>
 * <li>The requests of the 2 branches of the Parallel are open together, and the node after the Parallel starts after both
 * branches. It reads a value of each branch, and a value of the branch of the IF that executed.</li>
 * <li>After an error in 1 branch, the open request of the other branch ends, and its node shows {@code done}. No later node
 * starts, and the run shows {@code failed} with the error.</li>
 * </ul>
 * The external system gives the ticket 4711. The clock of the application moves only when a test moves it, and the default
 * admin of the setup starts and reads each run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunBranchesIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final String LATER = "2030-01-02T02:00:05Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	/** The external system is in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String SKIPPED = "/skipped";

	private static final String MESSAGES = "/messages";

	private static final String ARCHIVE = "/archive";

	private static final String CLOSED = "/closed";

	private static final String REPORTS = "/reports";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunBranchesIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheExternalSystem() {
		CLOCK.set(Instant.parse(START));
		external.release();
		external.server().resetAll();
		theTicketHasTheState("open");
		answer(OBJECTS, 201, 9001);
		answer(SKIPPED, 200, 8001);
		answer(MESSAGES, 200, 7001);
		answer(CLOSED, 200, 6001);
		external.server().stubFor(post(urlPathEqualTo(ARCHIVE)).willReturn(aResponse().withStatus(204)));
		external.server().stubFor(post(urlPathEqualTo(REPORTS)).willReturn(aResponse().withStatus(204)));
	}

	@Test
	void readGivesTheBranchElseAndNoStartedNodeOfThenWhenTheConditionIsFalse() {
		theTicketHasTheState("closed");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(WorkflowFixture.withAnIfAndAParallel()));

		assertThat(completed).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertNodes(completed, Map.of("getTickets_1", node("done", 200), "if_1", anIf("else"), "createCI_1", NOT_STARTED,
				"skipTicket_1", node("done", 200), "parallel_1", aNodeWithoutAResponse("done"), "notify_1",
				node("done", 200), "archive_1", node("done", 204), "closeTicket_1", node("done", 200), "sendReport_1",
				node("done", 204)));
		assertNoRequestTo(OBJECTS);
		assertTheReport("""
				{ "result": 8001, "message": 7001, "closed": 6001 }""");
	}

	@Test
	void readGivesTheBranchThenAndNoStartedNodeOfElseWhenTheConditionIsTrue() {
		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(WorkflowFixture.withAnIfAndAParallel()));

		assertThat(completed).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertNodes(completed, Map.of("getTickets_1", node("done", 200), "if_1", anIf("then"), "createCI_1",
				node("done", 201), "skipTicket_1", NOT_STARTED, "parallel_1", aNodeWithoutAResponse("done"), "notify_1",
				node("done", 200), "archive_1", node("done", 204), "closeTicket_1", node("done", 200), "sendReport_1",
				node("done", 204)));
		assertNoRequestTo(SKIPPED);
		assertTheReport("""
				{ "result": 9001, "message": 7001, "closed": 6001 }""");
	}

	/** The IF has no node in its 2 branches, and it is the last entry. */
	@Test
	void readGivesTheCompletedRunWithTheBranchWhenTheSelectedBranchIsEmpty() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("if_1", """
				{ "type": "if", "condition": "{#getTickets_1.rs.status} == 200" }
				""");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(WorkflowFixture.withNodes(nodes)));

		assertThat(completed).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertNodes(completed, Map.of("getTickets_1", node("done", 200), "if_1", anIf("then")));
	}

	/** The condition is only a reference to the state of the ticket, which is a text. */
	@Test
	void readGivesWrongResultAtTheIfAndNoLaterNodeWhenTheResultOfTheConditionIsAText() {
		ObjectNode workflow = WorkflowFixture.withAnIfAndAParallel();
		((ObjectNode) workflow.at("/draft/nodes/if_1")).put("condition", "{#getTickets_1.rs.body.$.state}");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(workflow));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(failed)).containsOnlyKeys("alias", "path", "code", "position", "message")
			.containsEntry("alias", "if_1")
			.containsEntry("path", "/draft/nodes/if_1/condition")
			.containsEntry("code", "wrong-result")
			.containsEntry("position", 0);
		assertNodes(failed, Map.of("getTickets_1", node("done", 200), "if_1", aNodeWithoutAResponse("failed"),
				"createCI_1", NOT_STARTED, "skipTicket_1", NOT_STARTED, "parallel_1", NOT_STARTED, "notify_1", NOT_STARTED,
				"archive_1", NOT_STARTED, "closeTicket_1", NOT_STARTED, "sendReport_1", NOT_STARTED));
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").hasSize(1);
	}

	/** Both requests start at 02:00:00, and the external system answers both of them 5 seconds later. */
	@Test
	void readGivesTheSameStartAndTheReportStartsLaterWhenTheRequestsOfBothBranchesAreOpenTogether() {
		external.holdAnswersTo(MESSAGES);
		external.holdAnswersTo(CLOSED);
		String run = start(WorkflowFixture.withAnIfAndAParallel());
		awaitTheRequestTo(MESSAGES);
		awaitTheRequestTo(CLOSED);
		assertNoRequestTo(REPORTS);
		CLOCK.set(Instant.parse(LATER));
		external.release();

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, run);

		assertThat(completed).as("the run record").containsEntry("state", "completed").containsEntry("endedAt", LATER);
		assertThat(RunAssertions.nodesOf(completed)).as("the nodes")
			.containsEntry("parallel_1", aNodeWithoutAResponse("done"))
			.containsEntry("notify_1", node("done", START, LATER, 200))
			.containsEntry("closeTicket_1", node("done", START, LATER, 200))
			.containsEntry("sendReport_1", node("done", LATER, LATER, 204));
	}

	/**
	 * The request of {@code closeTicket_1} gets 404 while the request of {@code notify_1} is open. The run stays open for this
	 * request, and the external system answers it 5 seconds later.
	 */
	@Test
	void readGivesTheErrorAndTheDoneNodeOfTheOtherBranchWhenANodeGets404DuringAnOpenRequest() {
		external.server().stubFor(post(urlPathEqualTo(CLOSED)).willReturn(aResponse().withStatus(404)));
		external.holdAnswersTo(MESSAGES);
		external.holdAnswersTo(CLOSED);
		String run = start(WorkflowFixture.withAnIfAndAParallel());
		awaitTheRequestTo(MESSAGES);
		awaitTheRequestTo(CLOSED);
		external.releaseAnswersTo(CLOSED);
		assertStaysRunning(run);
		CLOCK.set(Instant.parse(LATER));
		external.releaseAnswersTo(MESSAGES);

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);

		assertThat(failed).as("the run record").containsEntry("state", "failed").containsEntry("endedAt", LATER);
		assertThat(singleErrorOf(failed)).containsOnlyKeys("alias", "path", "code", "statusCode", "message")
			.containsEntry("alias", "closeTicket_1")
			.containsEntry("path", "/draft/nodes/closeTicket_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 404);
		assertNodes(failed, Map.of("getTickets_1", node("done", 200), "if_1", anIf("then"), "createCI_1",
				node("done", 201), "skipTicket_1", NOT_STARTED, "parallel_1", aNodeWithoutAResponse("done"), "notify_1",
				node("done", START, LATER, 200), "archive_1", NOT_STARTED, "closeTicket_1",
				node("failed", START, START, 404), "sendReport_1", NOT_STARTED));
		assertNoRequestTo(ARCHIVE);
		assertNoRequestTo(REPORTS);
	}

	/** The fields of a node with a response that started and ended at 02:00:00: these 4 fields and no other one. */
	private static Map<String, Object> node(String state, int statusCode) {
		return node(state, START, START, statusCode);
	}

	private static Map<String, Object> node(String state, String startedAt, String endedAt, int statusCode) {
		return Map.of("state", state, "startedAt", startedAt, "endedAt", endedAt, "statusCode", statusCode);
	}

	/** The fields of an IF whose condition has a truth value. */
	private static Map<String, Object> anIf(String branch) {
		return Map.of("state", "done", "startedAt", START, "endedAt", START, "branch", branch);
	}

	/** The fields of a Parallel, and of an IF whose condition failed. */
	private static Map<String, Object> aNodeWithoutAResponse(String state) {
		return Map.of("state", state, "startedAt", START, "endedAt", START);
	}

	/** The run record has these nodes and no other one, and each node has only these fields. */
	private static void assertNodes(Map<String, Object> run, Map<String, Map<String, Object>> expected) {
		assertThat(RunAssertions.nodesOf(run)).as("the nodes of the run").containsExactlyInAnyOrderEntriesOf(expected);
	}

	private static void theTicketHasTheState(String state) {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711, "state": "%s" }""".formatted(state))));
	}

	/** The external system answers each request to the path with the status code and an object with only the ID. */
	private static void answer(String path, int statusCode, int id) {
		external.server().stubFor(post(urlPathEqualTo(path))
			.willReturn(okJson("{ \"id\": %d }".formatted(id)).withStatus(statusCode)));
	}

	private static void awaitTheRequestTo(String path) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(1, anyRequestedFor(urlPathEqualTo(path))));
	}

	private static void assertNoRequestTo(String path) {
		assertThat(external.server().findAll(anyRequestedFor(urlPathEqualTo(path))))
			.as("the requests to %s", path)
			.isEmpty();
	}

	/** The external system got 1 report with this JSON object as its body. */
	private static void assertTheReport(String body) {
		external.server().verify(1, postRequestedFor(urlPathEqualTo(REPORTS)).withRequestBody(equalToJson(body)));
	}

	/** The run record shows an open run for 1 second. The engine needs some milliseconds for an answer in this time. */
	private void assertStaysRunning(String run) {
		await().during(Duration.ofSeconds(1))
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record")
				.containsEntry("state", "running")
				.containsEntry("startedAt", START)
				.containsEntry("endedAt", null));
	}

	/**
	 * Makes the workflow for the default admin with a workflow name of its own, starts it, and gives the run ID. Each URL
	 * with the host {@code api.example.com} gets the address of the external system.
	 */
	private String start(ObjectNode workflow) {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
		MvcTestResult start = RunRequests.start(mvc, sessionJwt, key);
		RunAssertions.assertWaiting(start);
		return RunRequests.runOf(start);
	}

}
