package io.opencelium.core.monitoring.record;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.CurrentRounds;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.common.transport.NodeEndReport;
import io.opencelium.common.transport.NodeEndState;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RequestCounts;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.SilentTransport;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The reports of the engine change the run record of a run with the nodes {@code getTickets_1}, {@code createCI_1} and
 * {@code notify_1}.
 * <ul>
 * <li>No report waits for a write of the run record, and the write of the end starts after the write of the start.</li>
 * <li>When the write of the start fails, the write of the end still gives the complete run record.</li>
 * <li>A node that started and has no report of its end is failed at the end of the run.</li>
 * <li>An error in the code of a script has the line and the name of the error. Each other error has none of the 2
 * fields.</li>
 * <li>The start of a run that this process does not know gives a warning in the application log.</li>
 * <li>A node gets its state also when its alias is the name of a field of a node in the database.</li>
 * </ul>
 * The engine of the application gets no job message, so each report comes from the test. The run starts at 02:00:00, and
 * the clock of the application moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class EngineReportsIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final SilentTransport TRANSPORT = new SilentTransport();

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final Set<String> STORED_BEFORE_THE_ROUNDS = Set.of("code", "message", "alias", "path", "position",
			"line", "error", "reason", "step", "statusCode", "errorId", "missing");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, EngineReportsIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	/** The transport to an engine that never gets a job message, so only the test reports. */
	@TestBean
	JobMessageTransport jobMessageTransport;

	static JobMessageTransport jobMessageTransport() {
		return TRANSPORT;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	RunRepository runs;

	@Autowired
	OpenRuns openRuns;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	CurrentTenant currentTenant;

	@Autowired
	MongoTemplate mongo;

	@BeforeEach
	void resetTheClock() {
		CLOCK.set(START);
	}

	/** The database does not finish the first write until the engine reported the end of the run. */
	@Test
	void reportsReturnAndTheWriteOfTheEndWaitsWhenTheWriteOfTheStartIsOpen() {
		HeldFirstWrite writes = new HeldFirstWrite();
		EngineReports reports = reports(writes);
		String run = aWaitingRun();

		reports.runStarted(run, List.of("getTickets_1", "createCI_1", "notify_1"));
		reportADoneNode(reports, run, "getTickets_1", 200);
		reportADoneNode(reports, run, "createCI_1", 201);
		reportADoneNode(reports, run, "notify_1", 204);
		CLOCK.set(Instant.parse("2030-01-02T02:00:05Z"));
		reports.runEnded(new RunEndReport(run, RunEndState.COMPLETED, List.of(), List.of()));

		assertThat(writes.threads()).as("the threads of the writes before the end of the first write").isEqualTo(1);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record before the first write")
			.containsEntry("state", "waiting");
		writes.release();
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record after the writes")
			.containsEntry("state", "completed")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:00:05Z")
			.containsEntry("errors", List.of())
			.containsEntry("nodes",
					Map.of("getTickets_1", node("done", "2030-01-02T02:00:00Z", 200), "createCI_1",
							node("done", "2030-01-02T02:00:00Z", 201), "notify_1",
							node("done", "2030-01-02T02:00:00Z", 204)));
	}

	/** The JVM gives no thread for the first write. The log shows the class of the fault and not its text. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void endGivesTheCompleteRunRecordWhenTheWriteOfTheStartGetsNoThread(CapturedOutput output) {
		String text = "text-" + UUID.randomUUID();
		EngineReports reports = reports(failingFirst(new OutOfMemoryError(text)));
		String run = aWaitingRun();

		reports.runStarted(run, List.of("getTickets_1", "createCI_1", "notify_1"));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the lost write")
			.containsEntry("state", "waiting");
		reportADoneNode(reports, run, "getTickets_1", 200);
		CLOCK.set(Instant.parse("2030-01-02T02:00:05Z"));
		reports.runEnded(new RunEndReport(run, RunEndState.FAILED, List.of(anInternalError()), List.of()));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:00:05Z")
			.containsEntry("nodes", Map.of("getTickets_1", node("done", "2030-01-02T02:00:00Z", 200), "createCI_1",
					NOT_STARTED, "notify_1", NOT_STARTED));
		assertThat(linesWith(output, run)).as("the log lines with the run ID")
			.singleElement()
			.asString()
			.contains("ERROR", "java.lang.OutOfMemoryError");
		assertThat(output.getAll()).as("the application log").doesNotContain(text);
	}

	/** A defect of the engine ends the run while the second node is open. */
	@Test
	void endFailsTheNodeAtTheEndOfTheRunWhenTheNodeHasNoReportOfItsEnd() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		String run = aWaitingRun();

		reports.runStarted(run, List.of("getTickets_1", "createCI_1", "notify_1"));
		reportADoneNode(reports, run, "getTickets_1", 200);
		CLOCK.set(Instant.parse("2030-01-02T02:00:02Z"));
		reports.nodeStarted(run, "createCI_1", CurrentRounds.NONE);
		CLOCK.set(Instant.parse("2030-01-02T02:00:05Z"));
		reports.runEnded(new RunEndReport(run, RunEndState.FAILED, List.of(anInternalError()), List.of()));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "failed")
			.containsEntry("nodes",
					Map.of("getTickets_1", node("done", "2030-01-02T02:00:00Z", 200), "createCI_1",
							Map.of("state", "failed", "startedAt", "2030-01-02T02:00:02Z", "endedAt",
									"2030-01-02T02:00:05Z"),
							"notify_1", NOT_STARTED));
	}

	@Test
	void endGivesTheLineAndTheNameOfTheErrorOnlyForTheErrorOfAScriptWhenTheRunFails() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		String run = aWaitingRun();
		ReportedError ofAScript = new ReportedError("createCI_1", "/draft/nodes/createCI_1/request/body/$oc_script",
				"script-failed", null, 3, "TypeError", null, null, null, null, "The script stopped with an error.");

		reports.runStarted(run, List.of("getTickets_1", "createCI_1", "notify_1"));
		reports.runEnded(new RunEndReport(run, RunEndState.FAILED, List.of(ofAScript, anInternalError()), List.of()));

		assertThat(RunAssertions.errorsOf(RunRequests.awaitTheEnd(mvc, run))).as("the errors of the run")
			.containsExactly(
					Map.of("alias", "createCI_1", "path", "/draft/nodes/createCI_1/request/body/$oc_script", "code",
							"script-failed", "line", 3, "error", "TypeError", "message",
							"The script stopped with an error."),
					Map.of("code", "internal-error", "errorId", "error-1", "message", "The engine has a defect."));
	}

	@Test
	void endGivesTheMistakeThenTheOpenNodeThenTheAcceptedErrorWhen1NodeHasBothKindsOfErrorsInItsRounds() {
		String run = aRunWithAMistakeAfterAnAcceptedErrorAndAnOpenNode();

		List<Map<String, Object>> errors = RunAssertions.errorsOf(RunRequests.awaitTheEnd(mvc, run));
		assertThat(errors).as("the errors of the run").hasSize(3);
		assertThat(errors.get(0)).as("the mistake")
			.isEqualTo(Map.of("alias", "createCI_1", "path", "/draft/nodes/createCI_1/request/body/title", "code",
					"missing-value", "reason", "no-place", "message", "The field has no value.", "round", List.of(2)));
		assertThat(errors.get(1)).as("the error of the open node")
			.containsOnlyKeys("code", "message", "alias", "path")
			.containsEntry("code", "process-ended")
			.containsEntry("alias", "notify_1");
		assertThat(errors.get(2)).as("the accepted error")
			.isEqualTo(Map.of("alias", "createCI_1", "path", "/draft/nodes/createCI_1", "code", "status-code",
					"statusCode", 404, "message", "The external system gave the status code 404.", "round", List.of(1)));
	}

	@Test
	void readGivesNoRoundForAnErrorWhenAnOlderVersionOfCoreStoredIt() {
		String run = aRunWithAMistakeAfterAnAcceptedErrorAndAnOpenNode();
		RunRequests.awaitTheEnd(mvc, run);
		Document stored = StoredRuns.find(mongo, run);
		stored.getList("errors", Document.class).getLast().keySet().retainAll(STORED_BEFORE_THE_ROUNDS);
		mongo.getCollection(StoredRuns.COLLECTION).replaceOne(new Document("_id", run), stored);

		List<Map<String, Object>> errors = RunAssertions.errorsOf(RunRequests.readAsTheDefaultAdmin(mvc, run));

		assertThat(errors.getFirst()).as("the error of this version").containsEntry("round", List.of(2));
		assertThat(errors.getLast()).as("the error of the older version")
			.containsEntry("code", "status-code")
			.doesNotContainKey("round");
	}

	/** An older version of core stored no repeats, and its run records must stay readable. */
	@Test
	void readGivesTheRepeatsOnlyForTheNodeWhoseRequestWentOutAgain() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		String run = aWaitingRun();
		reports.runStarted(run, List.of("getTickets_1", "createCI_1", "notify_1"));
		reports.nodeStarted(run, "getTickets_1", CurrentRounds.NONE);
		reports.nodeEnded(
				new NodeEndReport(run, "getTickets_1", NodeEndState.DONE, 200, null, CurrentRounds.NONE, 2));
		reportADoneNode(reports, run, "createCI_1", 201);
		reports.runEnded(new RunEndReport(run, RunEndState.COMPLETED, List.of(), List.of()));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("nodes",
				Map.of("getTickets_1",
						Map.of("state", "done", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:00:00Z",
								"statusCode", 200, "repeats", 2),
						"createCI_1", node("done", "2030-01-02T02:00:00Z", 201), "notify_1", NOT_STARTED));

		Document stored = StoredRuns.find(mongo, run);
		Object repeats = stored.get("nodes", Document.class).get("getTickets_1", Document.class).remove("repeats");
		assertThat(repeats).as("the stored repeats").isNotNull();
		mongo.getCollection(StoredRuns.COLLECTION).replaceOne(new Document("_id", run), stored);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record of an older version")
			.containsEntry("nodes",
					Map.of("getTickets_1", node("done", "2030-01-02T02:00:00Z", 200), "createCI_1",
							node("done", "2030-01-02T02:00:00Z", 201), "notify_1", NOT_STARTED));
	}

	@Test
	void readGivesTheSumOfTheRepeatsOfAllExecutionsWhenTheNodeIsInALoop() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		String run = aWaitingRun();
		reports.runStarted(run, List.of("loop_1", "createCI_1", "notify_1"));
		reports.nodeStarted(run, "loop_1", CurrentRounds.NONE);
		reports.loopHasRounds(run, "loop_1", CurrentRounds.NONE, 3);
		reportAnExecution(reports, run, 0, NodeEndState.DONE, 201, 1);
		reportAnExecution(reports, run, 1, NodeEndState.DONE, 201, 0);
		reportAnExecution(reports, run, 2, NodeEndState.FAILED, 503, 2);
		reports.nodeEnded(new NodeEndReport(run, "loop_1", NodeEndState.DONE, null, null, CurrentRounds.NONE));
		reports.runEnded(new RunEndReport(run, RunEndState.COMPLETED, List.of(), List.of()));

		assertThat(RunAssertions.nodesOf(RunRequests.awaitTheEnd(mvc, run)).get("createCI_1")).as("the node in the LOOP")
			.isEqualTo(Map.of("state", "failed", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:00:00Z",
					"executions", Map.of("running", 0, "done", 2, "failed", 1, "stopped", 0), "repeats", 3));
	}

	/** An older version of core stored no numbers of the requests, and its run records must stay readable. */
	@Test
	void readGivesTheNumbersOfTheRequestsOnlyForTheNodesThatDividedTheirList() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		String run = aWaitingRun();
		reports.runStarted(run, List.of("getTickets_1", "createCI_1", "notify_1"));
		reportADoneNode(reports, run, "getTickets_1", 200);
		reportADividedNode(reports, run, "createCI_1", NodeEndState.FAILED, new RequestCounts(3, 2, 1));
		reportADividedNode(reports, run, "notify_1", NodeEndState.DONE, new RequestCounts(0, 0, 0));
		reports.runEnded(new RunEndReport(run, RunEndState.COMPLETED, List.of(), List.of()));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("nodes", Map.of("getTickets_1",
				node("done", "2030-01-02T02:00:00Z", 200), "createCI_1",
				Map.of("state", "failed", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:00:00Z", "requests",
						Map.of("total", 3, "done", 2, "failed", 1)),
				"notify_1", Map.of("state", "done", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:00:00Z",
						"requests", Map.of("total", 0, "done", 0, "failed", 0))));

		Document stored = StoredRuns.find(mongo, run);
		Document node = stored.get("nodes", Document.class).get("createCI_1", Document.class);
		assertThat(List.of("requestsTotal", "requestsDone", "requestsFailed")).as("the stored numbers")
			.allSatisfy(field -> assertThat(node.remove(field)).as(field).isNotNull());
		mongo.getCollection(StoredRuns.COLLECTION).replaceOne(new Document("_id", run), stored);
		assertThat(RunAssertions.nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("createCI_1"))
			.as("the node of an older version")
			.isEqualTo(Map.of("state", "failed", "startedAt", "2030-01-02T02:00:00Z", "endedAt",
					"2030-01-02T02:00:00Z"));
	}

	@Test
	void readGivesTheSumOfTheRequestsOfAllExecutionsWhenTheNodeIsInALoop() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		String run = aWaitingRun();
		reports.runStarted(run, List.of("loop_1", "createCI_1", "notify_1"));
		reports.nodeStarted(run, "loop_1", CurrentRounds.NONE);
		reports.loopHasRounds(run, "loop_1", CurrentRounds.NONE, 3);
		reportADividedExecution(reports, run, 0, NodeEndState.FAILED, new RequestCounts(3, 2, 1));
		reportADividedExecution(reports, run, 1, NodeEndState.DONE, new RequestCounts(0, 0, 0));
		reportADividedExecution(reports, run, 2, NodeEndState.DONE, new RequestCounts(4, 4, 0));
		reports.nodeEnded(new NodeEndReport(run, "loop_1", NodeEndState.DONE, null, null, CurrentRounds.NONE));
		reports.runEnded(new RunEndReport(run, RunEndState.COMPLETED, List.of(), List.of()));

		assertThat(RunAssertions.nodesOf(RunRequests.awaitTheEnd(mvc, run)).get("createCI_1")).as("the node in the LOOP")
			.isEqualTo(Map.of("state", "failed", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:00:00Z",
					"executions", Map.of("running", 0, "done", 2, "failed", 1, "stopped", 0), "requests",
					Map.of("total", 7, "done", 6, "failed", 1)));
	}

	/** An older version of core stored none of the 2 numbers of an error, and its run records must stay readable. */
	@Test
	void readGivesTheRequestAndTheElementOnlyForAnErrorThatHasThem() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		String run = aWaitingRun();
		reports.runStarted(run, List.of("getTickets_1", "createCI_1", "notify_1"));
		reports.runEnded(new RunEndReport(run, RunEndState.FAILED, List.of(anInternalError()),
				List.of(aFailedRequest("status-code", 0, null), aFailedRequest("element-too-large", 1, 0)), List.of()));

		assertThat(RunAssertions.errorsOf(RunRequests.awaitTheEnd(mvc, run))).as("the errors of the run")
			.containsExactly(
					Map.of("code", "internal-error", "errorId", "error-1", "message", "The engine has a defect."),
					Map.of("alias", "createCI_1", "path", "/draft/nodes/createCI_1", "code", "status-code", "message",
							"An error of the test.", "request", 0),
					Map.of("alias", "createCI_1", "path", "/draft/nodes/createCI_1", "code", "element-too-large", "message",
							"An error of the test.", "request", 1, "element", 0));

		Document stored = StoredRuns.find(mongo, run);
		Document last = stored.getList("errors", Document.class).getLast();
		assertThat(last.remove("request")).as("the stored request").isNotNull();
		assertThat(last.remove("element")).as("the stored element").isNotNull();
		mongo.getCollection(StoredRuns.COLLECTION).replaceOne(new Document("_id", run), stored);
		assertThat(RunAssertions.errorsOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).getLast())
			.as("the error of an older version")
			.containsOnlyKeys("alias", "path", "code", "message");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void startGivesAWarningAndWritesNothingWhenThisProcessDoesNotKnowTheRun(CapturedOutput output) {
		HeldFirstWrite writes = new HeldFirstWrite();
		String unknown = "run-" + UUID.randomUUID();

		reports(writes).runStarted(unknown, List.of("getTickets_1"));

		assertThat(linesWith(output, unknown)).as("the log lines with the run ID")
			.singleElement()
			.asString()
			.contains("WARN");
		assertThat(writes.threads()).as("the threads of the writes").isZero();
	}

	/** Spring Data takes a path like {@code nodes.state} for the field of a node, and not for the node with this alias. */
	@Test
	void writeStatesGivesTheStateOfEachNodeWhenItsAliasIsTheNameOfAStoredField() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		StoredOpenRunRecords records = new StoredOpenRunRecords(reports, openRuns, runs, currentTenant);
		String run = aWaitingRun();
		reports.runStarted(run, List.of("state", "startedAt", "statusCode", "rounds", "running", "requests"));
		await().untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run))
			.as("the run record after the start")
			.containsEntry("state", "running"));

		reportADoneNode(reports, run, "state", 200);
		reports.nodeStarted(run, "startedAt", CurrentRounds.NONE);
		reports.nodeStarted(run, "rounds", CurrentRounds.NONE);
		reports.loopHasRounds(run, "rounds", CurrentRounds.NONE, 3);
		reports.nodeStarted(run, "running", new CurrentRounds("rounds", List.of(0)));
		reports.nodeStarted(run, "requests", new CurrentRounds("rounds", List.of(0)));
		reports.nodeEnded(new NodeEndReport(run, "requests", NodeEndState.DONE, null, null,
				new CurrentRounds("rounds", List.of(0)), 0, new RequestCounts(3, 3, 0)));

		// The first call writes nothing when the thread that wrote the start did not end yet.
		await().untilAsserted(() -> {
			tenantRunner.run(TenantId.SELF_HOST, records::writeStatesAndFindStops);
			assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record").containsEntry("nodes",
					Map.of("state", node("done", "2030-01-02T02:00:00Z", 200), "startedAt",
							Map.of("state", "running", "startedAt", "2030-01-02T02:00:00Z"), "statusCode", NOT_STARTED, "rounds",
							Map.of("state", "running", "startedAt", "2030-01-02T02:00:00Z", "rounds", Map.of("total", 3, "ended", 0)),
							"running", Map.of("state", "running", "startedAt", "2030-01-02T02:00:00Z", "executions",
									Map.of("running", 1, "done", 0, "failed", 0, "stopped", 0)),
							"requests", Map.of("state", "running", "startedAt", "2030-01-02T02:00:00Z", "executions",
									Map.of("running", 0, "done", 1, "failed", 0, "stopped", 0), "requests",
									Map.of("total", 3, "done", 3, "failed", 0))));
		});
	}

	private EngineReports reports(ThreadFactory writeThreads) {
		return new EngineReports(runs, openRuns, tenantRunner, CLOCK, writeThreads, _ -> {
		});
	}

	/** Starts a new workflow of the default admin, and gives the run ID after the turn of the run. */
	private String aWaitingRun() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, admin,
				WorkflowFixture.withASequence().put("name", "Sync " + UUID.randomUUID()).toString()));
		String run = RunRequests.runOf(RunRequests.start(mvc, admin, key));
		TRANSPORT.awaitTheJobMessageOf(run);
		return run;
	}

	private static void reportADoneNode(EngineReports reports, String run, String alias, int statusCode) {
		reports.nodeStarted(run, alias, CurrentRounds.NONE);
		reports
			.nodeEnded(new NodeEndReport(run, alias, NodeEndState.DONE, statusCode, null, CurrentRounds.NONE));
	}

	/** The process of the run ends while a node of another branch is open. */
	private String aRunWithAMistakeAfterAnAcceptedErrorAndAnOpenNode() {
		EngineReports reports = reports(Thread.ofVirtual().factory());
		String run = aWaitingRun();
		reports.runStarted(run, List.of("loop_1", "createCI_1", "notify_1"));
		reports.nodeStarted(run, "notify_1", CurrentRounds.NONE);
		reports.nodeStarted(run, "loop_1", CurrentRounds.NONE);
		reports.loopHasRounds(run, "loop_1", CurrentRounds.NONE, 4);
		reportAnExecution(reports, run, 0, NodeEndState.DONE, 201);
		reportAnExecution(reports, run, 1, NodeEndState.FAILED, 404);
		reportAnExecution(reports, run, 2, NodeEndState.FAILED, null);
		reports.nodeEnded(new NodeEndReport(run, "loop_1", NodeEndState.STOPPED, null, null, CurrentRounds.NONE));
		ReportedError mistake = new ReportedError("createCI_1", "/draft/nodes/createCI_1/request/body/title",
				"missing-value", null, null, null, "no-place", null, null, null, "The field has no value.", List.of(2));
		ReportedError accepted = new ReportedError("createCI_1", "/draft/nodes/createCI_1", "status-code", null, null, null,
				null, null, 404, null, "The external system gave the status code 404.", List.of(1));
		reports.runEnded(new RunEndReport(run, RunEndState.FAILED, List.of(mistake), List.of(accepted), List.of()));
		return run;
	}

	private static void reportAnExecution(EngineReports reports, String run, int round, NodeEndState state,
			@Nullable Integer statusCode) {
		reportAnExecution(reports, run, round, state, statusCode, 0);
	}

	private static void reportAnExecution(EngineReports reports, String run, int round, NodeEndState state,
			@Nullable Integer statusCode, int repeats) {
		CurrentRounds rounds = new CurrentRounds("loop_1", List.of(round));
		reports.nodeStarted(run, "createCI_1", rounds);
		reports.nodeEnded(new NodeEndReport(run, "createCI_1", state, statusCode, null, rounds, repeats));
	}

	private static void reportADividedExecution(EngineReports reports, String run, int round, NodeEndState state,
			RequestCounts requests) {
		CurrentRounds rounds = new CurrentRounds("loop_1", List.of(round));
		reports.nodeStarted(run, "createCI_1", rounds);
		reports.nodeEnded(new NodeEndReport(run, "createCI_1", state, null, null, rounds, 0, requests));
	}

	private static void reportADividedNode(EngineReports reports, String run, String alias, NodeEndState state,
			RequestCounts requests) {
		reports.nodeStarted(run, alias, CurrentRounds.NONE);
		reports.nodeEnded(new NodeEndReport(run, alias, state, null, null, CurrentRounds.NONE, 0, requests));
	}

	private static ReportedError aFailedRequest(String code, int request, @Nullable Integer element) {
		return new ReportedError("createCI_1", "/draft/nodes/createCI_1", code, null, null, null, null, null, null, null,
				"An error of the test.", List.of(), request, element);
	}

	private static ReportedError anInternalError() {
		return new ReportedError(null, null, "internal-error", null, null, null, "error-1", "The engine has a defect.");
	}

	/** The fields of a node that started and ended at the same moment. */
	private static Map<String, Object> node(String state, String at, int statusCode) {
		return Map.of("state", state, "startedAt", at, "endedAt", at, "statusCode", statusCode);
	}

	private static List<String> linesWith(CapturedOutput output, String text) {
		return Arrays.stream(output.getAll().split("\n")).filter(line -> line.contains(text)).toList();
	}

	/** Gives no thread for the first write, and a thread for each later one. */
	private static ThreadFactory failingFirst(Error fault) {
		Queue<Error> faults = new ArrayDeque<>(List.of(fault));
		return write -> {
			Error next = faults.poll();
			if (next != null) {
				throw next;
			}
			return Thread.ofVirtual().unstarted(write);
		};
	}

	/**
	 * Holds the first write until the test releases it, as a database that does not answer. A report that waits for the
	 * write goes on after the longest wait, so the test fails and does not hang.
	 */
	private static final class HeldFirstWrite implements ThreadFactory {

		private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

		private final CountDownLatch released = new CountDownLatch(1);

		private final AtomicInteger threads = new AtomicInteger();

		@Override
		public Thread newThread(Runnable write) {
			boolean first = threads.incrementAndGet() == 1;
			return Thread.ofVirtual().unstarted(() -> {
				if (first) {
					awaitTheRelease();
				}
				write.run();
			});
		}

		void release() {
			released.countDown();
		}

		/** The number of the threads that the writes got. */
		int threads() {
			return threads.get();
		}

		private void awaitTheRelease() {
			try {
				released.await(LONGEST_WAIT.toMillis(), TimeUnit.MILLISECONDS);
			}
			catch (InterruptedException interrupted) {
				throw new IllegalStateException("The held write was interrupted.", interrupted);
			}
		}

	}

}
