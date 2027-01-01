package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.monitoring.TurnDecision;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/**
 * A start only makes a waiting run. Core examines the workflow later, at the turn of the run, and then the engine gets the
 * job message.
 * <ul>
 * <li>The response of a start waits for no turn. The run record shows no revision number and the workflow name of the
 * start. With a free place, a later read shows the open run and then its end, with the revision number.</li>
 * <li>An error of the checks shows only in a later read. The start has the status code 201 also then.</li>
 * <li>A run uses the workflow, the access levels and the settings of its turn, and not those of its start.</li>
 * <li>A run whose workflow was deleted during the wait does not start, and a run whose latest start time comes during the
 * wait does not start either. The engine gets no job message of them. Nobody can read the run record of a deleted workflow,
 * but the run is failed there with {@code workflow-not-found}, because an open run without an end stays open for all
 * time.</li>
 * <li>An unexpected error at the turn fails the run with {@code internal-error}, and its cause is only in the application
 * log.</li>
 * <li>Core makes only 2 job messages at the same time.</li>
 * <li>While core gives a run of a workflow with the choice {@code wait} its turn, the search for the next run already leaves
 * out the other runs of this workflow. With the choice {@code parallel}, 2 runs of a workflow can be in their turn.</li>
 * <li>2 core instances can both find that a workflow with the choice {@code wait} has no open run. Then the database
 * refuses the second turn. This is no error, and its run waits as before.</li>
 * <li>After its turn, a run does not wait any more for a turn, so it cannot get {@code start-too-late} from the clock. While
 * its process is alive, it waits for the engine. When the process does not come back, it is failed with
 * {@code downtime-too-long} at the end of the longest downtime. When the engine gets the job message too late, the engine
 * reports the end, also when a later run got its turn before this report.</li>
 * </ul>
 * To let a run wait without a turn, a test takes the 2 turns with 2 other runs, whose job messages the transport holds. The
 * workflow of a test has 1 raw request, {@code request_1}, to an external system in the same process. The clock of the
 * application stands at 02:00:00 and moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunTurnIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	/** The external system is in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/** In this time, core would give a turn or a job message that it must not give. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	private static final String TICKETS = "/tickets";

	private static final String ORDERS = "/orders";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunTurnIntegrationTest.class, () -> dataDir);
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

	@Autowired
	EngineKeys engineKeys;

	@Autowired
	SecondStartRule rule;

	@Autowired
	RunTurn turn;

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
	void resetTheClockTheDataAndTheFakes() {
		CLOCK.set(Instant.parse(START));
		StoredRuns.removeEach(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@AfterEach
	void letTheTurnsAndTheAnswersGo() {
		external.release();
		jobMessages.letGo();
	}

	@Test
	void startGivesAWaitingRunWithoutARevisionAndTheRunGoesToItsEndWhenAPlaceIsFree() {
		external.holdAnswersTo(TICKETS);
		String workflow = make(aRequestTo(TICKETS));

		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), workflow);

		assertThat(start).as("the start").hasStatus(HttpStatus.CREATED);
		assertThat(WorkflowRequests.fieldsOf(start)).as("the run record of the start")
			.containsEntry("state", "waiting")
			.containsEntry("workflow", workflowOf(workflow, "Sync tickets", null))
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", null)
			.containsEntry("errors", List.of());
		String run = RunRequests.runOf(start);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run during its request")
				.containsEntry("state", "running")
				.containsEntry("workflow", workflowOf(workflow, "Sync tickets", 1)));
		external.release();
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run after its request")
			.containsEntry("state", "completed")
			.containsEntry("workflow", workflowOf(workflow, "Sync tickets", 1));
	}

	/** Another OpenCelium user owns the connector, and it took the access level away before the start. */
	@Test
	void startGivesAWaitingRunAndALaterReadItsErrorsWhenTheChecksFindAnError() throws JSONException {
		LoggedInUser connectorOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String connector = makeAConnectorFor(owner, connectorOwner);
		String workflow = make(anOperationOf(connector));
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", connector);

		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), workflow);

		RunAssertions.assertWaiting(start);
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, RunRequests.runOf(start));
		assertConnectorNotUsable(failed);
		assertThat(failed).containsEntry("workflow", workflowOf(workflow, "Sync tickets", 1))
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", START);
		assertThat(jobMessages.all()).as("the job messages").isEmpty();
	}

	/** The transport holds the job message, so a start that waits for its turn gives no response. */
	@Test
	void startGivesItsResponseWhenTheTurnOfTheRunIsNotOver() {
		String workflow = make(aRequestTo(TICKETS));
		jobMessages.hold();

		String run = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow);

		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run during its turn")
			.containsEntry("state", "waiting");
		jobMessages.letGo();
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run after its turn").containsEntry("state", "completed");
	}

	@Test
	void readGivesTheNewNameAndRevisionAndTheRunSendsTheNewRequestWhenTheWorkflowChangesDuringTheWait() {
		String workflow = make(aRequestTo(TICKETS));
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = start(workflow);

		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), workflow, "\"1\"",
				aRequestTo(ORDERS).put("name", "Sync orders").toString()))
			.as("the change of the workflow").hasStatusOk();

		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the waiting run after the change")
			.containsEntry("state", "waiting")
			.containsEntry("workflow", workflowOf(workflow, "Sync tickets", null));
		jobMessages.letGo();
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run after its turn").containsEntry("state", "completed")
			.containsEntry("workflow", workflowOf(workflow, "Sync orders", 2));
		assertThat(pathsOfTheRequests()).as("the requests to the external system").containsExactly(ORDERS);
	}

	@Test
	void readGivesConnectorNotUsableWhenTheOwnerLosesExecuteOnTheConnectorDuringTheWait() throws JSONException {
		LoggedInUser connectorOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String connector = makeAConnectorFor(owner, connectorOwner);
		String workflow = make(anOperationOf(connector));
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = start(workflow);

		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", connector);
		jobMessages.letGo();

		assertConnectorNotUsable(RunRequests.awaitTheEnd(mvc, run));
		assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero();
	}

	/** The limit is 5 seconds at the start. */
	@Test
	void startGivesTheEngineTheLimitOfTheTurnWhenAnAdminChangesItDuringTheWait() {
		String workflow = make(aRequestTo(TICKETS));
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = start(workflow);

		SettingsRequests.set(mvc, "runs.max-path-seconds", "30");
		jobMessages.letGo();

		byte[] jobMessage = jobMessages.awaitTheOneOf(run);
		assertThat(new JobMessageOpen(engineKeys).open(jobMessage).orElseThrow().message().limits().maxPathSeconds())
			.as("the limit in the job message").isEqualTo(30);
	}

	/**
	 * The database holds a node type that this version does not know. An engine that got such a workflow would skip the node,
	 * because the order cannot hold an entry of an unknown type.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void readGivesInternalErrorAndTheLogItsCauseWhenCoreCannotReadTheWorkflowAtTheTurn(CapturedOutput output) {
		String workflow = make(aRequestTo(TICKETS));
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = start(workflow);

		StoredWorkflows.setField(mongo, workflow, "nodes.request_1.type", "webhook");
		jobMessages.letGo();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		Map<String, Object> error = RunAssertions.singleErrorOf(failed);
		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(error).as("the error").containsOnlyKeys("code", "message", "errorId")
			.containsEntry("code", "internal-error");
		assertThat((String) error.get("errorId")).as("the error ID").isNotBlank();
		assertThat(output.getAll()).as("the application log").contains((String) error.get("errorId"));
		assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero();
		assertThat(pathsOfTheRequests()).as("the requests to the external system").isEmpty();
	}

	/** The later run shows that core gave the turns after the delete. */
	@Test
	void startGivesTheEngineNoJobMessageWhenTheOwnerDeletesTheWorkflowDuringTheWait() {
		String deleted = make(aRequestTo(TICKETS));
		String other = make(aRequestTo(ORDERS).put("name", "Sync orders"));
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = start(deleted);
		String later = start(other);

		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), deleted)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
		jobMessages.letGo();

		assertThat(RunRequests.awaitTheEnd(mvc, later)).as("the later run").containsEntry("state", "completed");
		assertGetsNoJobMessage(run);
		LoginRequests.assertProblem(RunRequests.read(mvc, owner.sessionJwt(), run), HttpStatus.NOT_FOUND,
				"run-not-found");
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.find(mongo, run)).as("the stored run record")
				.containsEntry("state", "failed")
				.containsEntry("endedAt", Date.from(Instant.parse(START))));
		assertThat(StoredRuns.find(mongo, run).getList("errors", Document.class)).as("the stored errors")
			.extracting(error -> error.getString("code"), error -> error.getString("alias"))
			.containsExactly(tuple("workflow-not-found", null));
	}

	/** 3 runs wait for a turn at the same time, and the transport holds the job messages. */
	@Test
	void startMakesOnly2JobMessagesAtTheSameTimeWhen3RunsWait() {
		String workflow = make(aRequestTo(TICKETS));
		jobMessages.hold();

		List<String> runs = Stream
			.generate(() -> RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow))
			.limit(3)
			.toList();

		awaitTheHeldJobMessages(2);
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.all()).as("the job messages").hasSize(2));
		assertThat(runs).filteredOn(run -> revisionOf(run) == null).as("the runs without a turn").hasSize(1);
		jobMessages.letGo();
		assertThat(runs).allSatisfy(run -> {
			assertThat(RunRequests.awaitTheEnd(mvc, run)).containsEntry("state", "completed");
			assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isEqualTo(1L);
		});
	}

	/** The first run is in its turn, and the database shows nothing of it. The queue gives no turn during the test. */
	@Test
	void findNextGivesTheLaterRunOfAnotherWorkflowWhenARunOfAWorkflowWithWaitIsInItsTurn() {
		String workflow = make(aWorkflowWith("wait"));
		String another = make(aRequestTo(ORDERS).put("name", "Sync orders"));
		RunRequests.holdTheTurns(mvc, jobMessages);
		WaitingRun inItsTurn = startALaterRun(workflow);
		startALaterRun(workflow);
		WaitingRun ofAnotherWorkflow = startALaterRun(another);

		assertThat(findNextDuringTheTurnOf(inItsTurn)).as("the next run").contains(ofAnotherWorkflow);
	}

	@Test
	void findNextGivesTheNextRunOfTheSameWorkflowWhenARunOfAWorkflowWithParallelIsInItsTurn() {
		String workflow = make(aWorkflowWith("parallel"));
		RunRequests.holdTheTurns(mvc, jobMessages);
		WaitingRun inItsTurn = startALaterRun(workflow);
		WaitingRun next = startALaterRun(workflow);
		startALaterRun(workflow);

		assertThat(findNextDuringTheTurnOf(inItsTurn)).as("the next run").contains(next);
	}

	private Optional<WaitingRun> findNextDuringTheTurnOf(WaitingRun inItsTurn) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> rule.findNext(Set.of(inItsTurn)));
	}

	/** The start is 1 second after the last one, so the earlier runs come first in the run queue. */
	private WaitingRun startALaterRun(String workflow) {
		CLOCK.advance(Duration.ofSeconds(1));
		return new WaitingRun(start(workflow), workflow);
	}

	/**
	 * The queue gives no turn during the test, so the test gives the 2 turns itself. The first run gets only its turn, and no
	 * engine gets it. The transport holds each job message, so a second turn that the database does not refuse gives no result.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void giveLeavesTheSecondRunWaitingWhenBothRunsOfAWorkflowWithWaitWereFoundBeforeTheFirstTurn(CapturedOutput output) {
		String workflow = make(aWorkflowWith("wait"));
		RunRequests.holdTheTurns(mvc, jobMessages);
		WaitingRun first = new WaitingRun(start(workflow), workflow);
		WaitingRun second = new WaitingRun(start(workflow), workflow);
		Document waiting = StoredRuns.find(mongo, second.run());

		assertThat(TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> rule.giveTurn(first))).as("the first turn")
			.isInstanceOf(TurnDecision.Given.class);
		CompletableFuture<TurnResult> refused = CompletableFuture.supplyAsync(
				() -> TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> turn.give(second)),
				Thread::startVirtualThread);

		assertThat(refused).as("the result of the second turn").succeedsWithin(LONGEST_WAIT)
			.isEqualTo(TurnResult.WORKFLOW_RESERVED);
		assertThat(StoredRuns.find(mongo, second.run())).as("the stored second run after its refused turn").isEqualTo(waiting);
		assertThat(jobMessages.numberOf(second.run())).as("the job messages of the second run").isZero();
		assertThat(output.getAll()).as("the application log").doesNotContain(second.run());
	}

	/** The latest start time is 03:00:00. The later run shows that core gave the turns after this time. */
	@Test
	void startGivesTheEngineNoJobMessageWhenTheLatestStartTimeComesDuringTheWait() {
		String workflow = make(aRequestTo(TICKETS));
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = start(workflow);

		CLOCK.set(Instant.parse("2030-01-02T03:00:00Z"));
		jobMessages.letGo();
		String later = RunRequests
			.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));

		jobMessages.awaitTheOneOf(later);
		assertGetsNoJobMessage(run);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run without a turn")
			.containsEntry("state", "failed")
			.containsEntry("endedAt", "2030-01-02T03:00:00Z")
			.containsEntry("workflow", workflowOf(workflow, "Sync tickets", null));
		assertOnlyTheError(run, "start-too-late");
	}

	/** The copy is the run record that a process leaves which ends between the turn of the run and its start. */
	@Test
	void readGivesDowntimeTooLongAndNotStartTooLateWhenTheProcessEndsAfterTheTurn() {
		String workflow = make(aRequestTo(TICKETS));
		jobMessages.hold();
		String run = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow);
		awaitTheHeldJobMessages(1);
		String lost = StoredRuns.keepACopy(mongo, run);

		CLOCK.set(Instant.parse("2030-01-03T01:59:59.999Z"));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, lost)).as("the run before the end of the 24 hours")
			.containsEntry("state", "waiting");

		CLOCK.set(Instant.parse("2030-01-03T02:00:01Z"));
		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, lost);
		assertThat(failed).as("the run after 24 hours").containsEntry("state", "failed")
			.containsEntry("endedAt", START)
			.containsEntry("startedAt", null);
		assertOnlyTheError(lost, "downtime-too-long");

		CLOCK.set(Instant.parse("2030-01-03T03:00:00Z"));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, lost)).as("the run 1 hour later").isEqualTo(failed);
	}

	/** The longest downtime is 1 hour. Each sign of life of the process, which is alive, moves the end of this time. */
	@Test
	void readGivesTheWaitingRunWhenTheEngineDidNotStartItAndItsProcessIsAliveAfterTheLongestDowntime() {
		SettingsRequests.set(mvc, "runs.max-downtime-hours", "1");
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "120");
		String workflow = make(aRequestTo(TICKETS));
		jobMessages.hold();
		String run = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow);
		awaitTheHeldJobMessages(1);

		awaitASignOfLifeAt(run, "2030-01-02T02:25:00Z");
		awaitASignOfLifeAt(run, "2030-01-02T02:50:00Z");
		awaitASignOfLifeAt(run, "2030-01-02T03:15:00Z");

		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run after 75 minutes")
			.containsEntry("state", "waiting");
		jobMessages.letGo();
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run after the hold").containsEntry("state", "completed");
	}

	/** The longest wait is 1 minute here. The job message needs this minute on its way to the engine. */
	@Test
	void readGivesStartTooLateWithEachNodeWhenTheEngineGetsTheJobMessageAtTheLatestStartTime() {
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "1");
		String workflow = make(aRequestTo(TICKETS));
		jobMessages.changeEach(jobMessage -> {
			CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
			return jobMessage;
		});

		String run = start(workflow);

		jobMessages.awaitTheOneOf(run);
		assertStartTooLateAfterTheTurnAt("2030-01-02T02:01:00Z", run, workflow);
		assertThat(pathsOfTheRequests()).as("the requests to the external system").isEmpty();
	}

	/**
	 * The longest wait is 1 minute here. The job message of the first run is on its way to the engine at the latest start time
	 * of this run, 02:01:00. A second run gets its turn then, before the engine reports the first one.
	 */
	@Test
	void readGivesStartTooLateWithEachNodeWhenALaterRunGetsItsTurnBeforeTheReportOfTheLateRun() {
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "1");
		String workflow = make(aRequestTo(TICKETS));
		jobMessages.hold();
		String late = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow);
		awaitTheHeldJobMessages(1);

		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
		String next = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow);
		awaitTheHeldJobMessages(2);
		jobMessages.letGo();

		assertThat(RunRequests.awaitTheEnd(mvc, next)).as("the later run").containsEntry("state", "completed");
		assertStartTooLateAfterTheTurnAt("2030-01-02T02:01:00Z", late, workflow);
		assertThat(pathsOfTheRequests()).as("the requests to the external system").containsExactly(TICKETS);
	}

	/** The end is the report of the engine. So the run record has the revision number of the turn and the node. */
	private void assertStartTooLateAfterTheTurnAt(String endedAt, String run, String workflow) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", endedAt)
			.containsEntry("workflow", workflowOf(workflow, "Sync tickets", 1))
			.containsEntry("nodes", Map.of("request_1", Map.of("state", "not-started")));
		assertOnlyTheError(run, "start-too-late");
	}

	/** The run has 1 error for the full run, and it has this code. */
	private void assertOnlyTheError(String run, String code) {
		assertThat(RunAssertions.singleErrorOf(RunRequests.readAsTheDefaultAdmin(mvc, run))).as("the error of the run")
			.containsOnlyKeys("code", "message")
			.containsEntry("code", code);
	}

	private static void assertConnectorNotUsable(Map<String, Object> failed) throws JSONException {
		RunAssertions.assertFailed(failed, """
				[
				  { "code": "connector-not-usable", "alias": "request_1", "path": "/draft/nodes/request_1/connector" }
				]
				""");
	}

	private void assertGetsNoJobMessage(String run) {
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero());
	}

	private void awaitTheHeldJobMessages(int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.held()).as("the held job messages").isEqualTo(number));
	}

	/** Moves the clock, and waits until the process wrote a sign of life at this time. */
	private void awaitASignOfLifeAt(String run, String time) {
		CLOCK.set(Instant.parse(time));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.signOfLifeOf(mongo, run)).as("the sign of life in the run record")
				.isEqualTo(Instant.parse(time)));
	}

	/** The workflow in a run record; the revision number is {@code null} before the turn of the run. */
	private static Map<String, Object> workflowOf(String key, String name, Integer revision) {
		Map<String, Object> workflow = new HashMap<>(Map.of("key", key, "name", name));
		workflow.put("revision", revision);
		return workflow;
	}

	private Object revisionOf(String run) {
		return ((Map<?, ?>) RunRequests.readAsTheDefaultAdmin(mvc, run).get("workflow")).get("revision");
	}

	private static List<String> pathsOfTheRequests() {
		return external.server().getAllServeEvents().stream().map(event -> event.getRequest().getUrl()).toList();
	}

	/** Makes a connector of the other OpenCelium user on which the user has {@code execute}, and gives its key. */
	private String makeAConnectorFor(LoggedInUser user, LoggedInUser connectorOwner) {
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, connectorOwner);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, user, "execute", connector);
		return connector;
	}

	private static ObjectNode anOperationOf(String connector) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector)).put("name", "Sync tickets");
	}

	private static ObjectNode aWorkflowWith(String secondStart) {
		ObjectNode workflow = aRequestTo(TICKETS);
		workflow.putObject("settings").put("secondStart", secondStart);
		return workflow;
	}

	private static ObjectNode aRequestTo(String path) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), path)).put("name", "Sync tickets");
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** The owner starts the workflow. Gives the run ID. */
	private String start(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
	}

	/** Puts the record of the job messages between core and the transport of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
