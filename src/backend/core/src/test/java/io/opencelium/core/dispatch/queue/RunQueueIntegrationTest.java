package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.JobMessageChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.HeldScriptEngine;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The setting {@code runs.max-parallel} gives the number of the places of core. A run is open from its turn to its end, and
 * it uses 1 place in this time.
 * <ul>
 * <li>Without a free place, a run waits. It has no revision number, and the engine gets nothing of it. It starts at once when
 * an open run ends. The run that waits longest starts first.</li>
 * <li>A change of the setting applies without a restart. A larger number starts the next waiting runs. A smaller one stops no
 * open run and removes no waiting run.</li>
 * <li>Each end of a run gives its place back: a completed or a failed run, a stop, an error of the checks at the turn, a
 * latest start time that comes after the turn, a job message that the engine refuses, and an unexpected error, also when the
 * run record does not get this error. A run whose latest start time comes during its wait uses no place.</li>
 * <li>When the database refuses the write of a turn, the run waits and gets its turn later.</li>
 * <li>With a broker host in the settings, core cannot execute a run, so a run fails at once, also without a free place.</li>
 * <li>Core holds the data of its open runs only: the engine gets no more job messages than there are places.</li>
 * </ul>
 * Most tests use 1 place. The run in this place has an open request, and the external system answers it when the test
 * permits it. The clock of the application stands at 02:00:00 and moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunQueueIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	private static final String MAX_PARALLEL = "runs.max-parallel";

	private static final String MAX_WAIT = "runs.max-wait-minutes";

	/** In this time, core examines its run queue again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** Less than 2 intervals of 5 seconds between the looks of core into its run queue. */
	private static final Duration LONGEST_TIME_OF_3_TURNS_AT_ONCE = Duration.ofSeconds(8);

	/** In this time, core would give a turn that it must not give. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	private static final String TICKETS = "/tickets";

	private static final String ORDERS = "/orders";

	private static final String REPORTS = "/reports";

	private static final Map<String, String> A_SCRIPT = Map.of("script_1",
			"{ \"type\": \"script\", \"code\": \"return 5;\" }");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunQueueIntegrationTest.class, () -> dataDir);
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
	HeldScriptEngine scripts;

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

	/** So no run of this test uses a place during the next one. */
	@AfterEach
	void letEachRunEnd() {
		mongo.getCollection(StoredRuns.COLLECTION)
			.deleteMany(new Document("state", "waiting").append("turnAt", null));
		scripts.letGo();
		external.release();
		jobMessages.letGo();
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(numberOfTheOpenRuns()).as("the open runs after the test").isZero());
	}

	@Test
	void startKeepsTheRunWaitingUntilTheOpenRunEndsWhenNoPlaceIsFree() {
		setThePlaces(1);
		String open = startARunWithAnOpenRequestTo(TICKETS);

		String run = start(aRequestTo(ORDERS));

		assertWaits(run);
		assertThat(pathsOfTheRequests()).as("the requests during the wait").containsExactly(TICKETS);
		assertThat(read(open)).as("the run in the place").containsEntry("state", "running");
		external.release();
		assertCompletes(run);
		assertCompletes(open);
		assertThat(pathsOfTheRequests()).as("the requests of the 2 runs").containsExactlyInAnyOrder(TICKETS, ORDERS);
	}

	/**
	 * The 3 runs start to wait 1 second after each other. Then each of them needs the place of the run before it, and each end
	 * must give the next turn at once. So the 3 runs need less than 1 second together, and a slow computer needs some seconds.
	 * When core only examines its run queue each 5 seconds, there are 2 full intervals between the first and the third turn, so
	 * the last run ends after 10 seconds or more. The limit of 8 seconds is between these 2 times.
	 */
	@Test
	void theOldestWaitingRunStartsFirstAndAtOnceWhenAPlaceGetsFree() {
		setThePlaces(1);
		String open = startARunWithAnOpenRequestTo(TICKETS);
		String oldest = startAt("2030-01-02T02:00:01Z", aRequestTo(ORDERS));
		String second = startAt("2030-01-02T02:00:02Z", aRequestTo(ORDERS));
		String youngest = startAt("2030-01-02T02:00:03Z", aRequestTo(ORDERS));
		assertWaits(oldest);

		external.release();

		await().atMost(LONGEST_TIME_OF_3_TURNS_AT_ONCE)
			.untilAsserted(() -> assertThat(read(youngest)).as("the last run").containsEntry("state", "completed"));
		assertThat(jobMessages.runs()).as("the runs in the order of their turns")
			.containsExactly(open, oldest, second, youngest);
	}

	@Test
	void aHigherNumberOfPlacesStartsTheOldestWaitingRunWithoutARestart() {
		setThePlaces(1);
		String open = startARunWithAnOpenRequestTo(TICKETS);
		external.holdAnswersTo(ORDERS);
		String oldest = startAt("2030-01-02T02:00:01Z", aRequestTo(ORDERS));
		String youngest = startAt("2030-01-02T02:00:02Z", aRequestTo(ORDERS));
		assertWaits(oldest);

		setThePlaces(2);

		awaitTheRequests(TICKETS, ORDERS);
		assertWaits(youngest);
		assertThat(jobMessages.runs()).as("the runs with a turn").containsExactly(open, oldest);
		assertThat(read(open)).as("the run in the first place").containsEntry("state", "running");
		external.release();
		assertCompletes(youngest);
	}

	/** After the change, 2 runs are open and only 1 place exists. So the end of the first one gives no place free. */
	@Test
	void aLowerNumberOfPlacesStopsNoOpenRunAndRemovesNoWaitingRun() {
		setThePlaces(2);
		String first = startARunWithAnOpenRequestTo(TICKETS);
		external.holdAnswersTo(ORDERS);
		String second = start(aRequestTo(ORDERS));
		awaitTheRequests(TICKETS, ORDERS);
		String waiting = start(aRequestTo(REPORTS));

		setThePlaces(1);

		assertWaits(waiting);
		assertThat(List.of(first, second)).as("the open runs after the change")
			.allSatisfy(run -> assertThat(read(run)).containsEntry("state", "running"));
		external.releaseAnswersTo(TICKETS);
		assertCompletes(first);
		assertWaits(waiting);
		external.releaseAnswersTo(ORDERS);
		assertCompletes(second);
		assertCompletes(waiting);
	}

	@Test
	void theNextRunStartsWhenTheOpenRunFails() {
		setThePlaces(1);
		external.server().stubFor(any(urlPathEqualTo(TICKETS)).willReturn(aResponse().withStatus(404)));
		String failing = startARunWithAnOpenRequestTo(TICKETS);
		String next = startALaterRun(aRequestTo(ORDERS));

		external.release();

		assertFailsWith(failing, "status-code");
		assertCompletes(next);
	}

	/** The run has 3 requests in sequence, and the stop comes during the first one. */
	@Test
	void theNextRunStartsWhenAnOpenCeliumUserStopsTheOpenRun() {
		setThePlaces(1);
		external.holdAnswersTo(TICKETS);
		String stopped = start(WorkflowFixture.withASequence()
			.put("name", "Sync " + UUID.randomUUID())
			.toString()
			.replace("https://api.example.com", external.url()));
		awaitTheRequests(TICKETS);
		String next = startALaterRun(aRequestTo(ORDERS));

		assertThat(RunRequests.stop(mvc, owner.sessionJwt(), stopped)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.stops()).as("the stops that the engine got").contains(stopped));
		external.release();

		assertThat(RunRequests.awaitTheEnd(mvc, stopped)).as("the stopped run").containsEntry("state", "stopped");
		assertCompletes(next);
	}

	/**
	 * During the wait, the owner deletes the workflow of the first run, the owner loses the connector of the second run, and
	 * the database gets a node type that core does not know for the third run. Each of them gets the only place, and no engine
	 * reports its end.
	 */
	@Test
	void theNextRunStartsWhenEachRunBeforeItFailsAtItsTurn() {
		LoggedInUser connectorOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, connectorOwner);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "execute", connector);
		String toDelete = make(aRequestTo(ORDERS));
		String withTheConnector = make(aWorkflowWith("""
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector)));
		String toDamage = make(aRequestTo(ORDERS));
		setThePlaces(1);
		startARunWithAnOpenRequestTo(TICKETS);
		String withoutAWorkflow = startByKey(toDelete);
		CLOCK.advance(Duration.ofSeconds(1));
		String withoutAccess = startByKey(withTheConnector);
		CLOCK.advance(Duration.ofSeconds(1));
		String notReadable = startByKey(toDamage);
		String next = startALaterRun(aRequestTo(REPORTS));
		assertWaits(next);

		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), toDelete)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, owner, "none", connector);
		StoredWorkflows.setField(mongo, toDamage, "nodes.request_1.type", "webhook");
		external.release();

		assertCompletes(next);
		assertFailsWith(withoutAccess, "connector-not-usable");
		assertFailsWith(notReadable, "internal-error");
		assertThat(StoredRuns.find(mongo, withoutAWorkflow)).as("the stored run of the deleted workflow")
			.containsEntry("state", "failed");
		assertThat(pathsOfTheRequests()).as("the requests").containsExactlyInAnyOrder(TICKETS, REPORTS);
	}

	/** The first job message does not get to the engine, as with a transport that has a defect. */
	@Test
	void theNextRunStartsWhenTheTransportThrowsAtTheTurnOfTheRunBeforeIt() {
		setThePlaces(1);
		changeTheFirstJobMessage(_ -> {
			throw new IllegalStateException("The transport has a defect.");
		});

		String failing = start(aRequestTo(ORDERS));
		String next = startALaterRun(aRequestTo(REPORTS));

		assertFailsWith(failing, "internal-error");
		assertCompletes(next);
	}

	/**
	 * The transport throws, and from this moment the database refuses each write of a run record for 1 second. So the run
	 * record of the first run does not get its failure, and no engine reports an end of this run.
	 */
	@Test
	void theNextRunStartsWhenTheDatabaseRefusesTheFailureOfTheRunBeforeIt() {
		setThePlaces(1);
		jobMessages.hold();
		String failing = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), make(aRequestTo(ORDERS)));
		awaitAHeldJobMessage();
		CLOCK.advance(Duration.ofSeconds(1));
		String next = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), make(aRequestTo(REPORTS)));

		AtomicBoolean refuses = new AtomicBoolean();
		try {
			changeTheFirstJobMessage(_ -> {
				StoredRuns.refuseEachWrite(mongo, true);
				refuses.set(true);
				throw new IllegalStateException("The transport has a defect.");
			});
			jobMessages.letGo();
			await().atMost(LONGEST_WAIT).untilTrue(refuses);
			await().during(TIME_OF_A_WRONG_TURN)
				.atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(List.of(read(failing), read(next))).as("the runs during the refusals")
					.allSatisfy(run -> assertThat(run).containsEntry("state", "waiting")));
		}
		finally {
			jobMessages.changeEach(UnaryOperator.identity());
			StoredRuns.refuseEachWrite(mongo, false);
		}

		assertCompletes(next);
		// The run record can stay without an end, and the end of the test waits for each open run.
		StoredRuns.remove(mongo, failing);
	}

	@Test
	void theNextRunStartsWhenTheEngineRefusesTheJobMessageOfTheRunBeforeIt() {
		setThePlaces(1);
		changeTheFirstJobMessage(JobMessageChanges::changeTheSignature);

		String refused = start(aRequestTo(ORDERS));
		String next = startALaterRun(aRequestTo(REPORTS));

		assertFailsWith(refused, "job-message-refused");
		assertCompletes(next);
	}

	/** The latest start time of the first run is 02:01:00, and its job message gets to the engine at this time. */
	@Test
	void theNextRunStartsWhenTheEngineGetsTheJobMessageOfTheRunBeforeItTooLate() {
		setThePlaces(1);
		jobMessages.hold();
		String late = startWithALongestWaitOf1Minute(aRequestTo(ORDERS));
		awaitAHeldJobMessage();
		String next = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), make(aRequestTo(REPORTS)));

		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
		assertWaits(next);
		jobMessages.letGo();

		assertFailsWith(late, "start-too-late");
		assertCompletes(next);
	}

	/**
	 * The script engine has no free thread until 02:01:00, the latest start time of the first run. The engine has the job
	 * message of this run in the meantime, and the run did not start.
	 */
	@Test
	void theNextRunStartsWhenTheRunBeforeItWaitsForTheScriptEngineUntilItsLatestStartTime() {
		setThePlaces(1);
		scripts.hold();
		String late = startWithALongestWaitOf1Minute(aScript());
		awaitTheRunsAtTheScriptEngine(1);
		String next = startALaterRun(aRequestTo(REPORTS));

		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
		assertWaits(next);
		scripts.endTheWaits();

		assertFailsWith(late, "start-too-late");
		assertCompletes(next);
	}

	/** The latest start time of the older run comes while it waits without a place. */
	@Test
	void theNextRunStartsWhenTheLatestStartTimeOfTheOlderRunCameDuringItsWait() {
		setThePlaces(1);
		startARunWithAnOpenRequestTo(TICKETS);
		String late = startWithALongestWaitOf1Minute(aRequestTo(ORDERS));
		String next = startALaterRun(aRequestTo(REPORTS));

		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
		external.release();

		assertCompletes(next);
		assertThat(jobMessages.numberOf(late)).as("the job messages of the late run").isZero();
		assertFailsWith(late, "start-too-late");
	}

	/**
	 * The database refuses each write of a run record for longer than the time in which core examines its run queue again. A
	 * second place is free then, so the turn of the waiting run fails at its first write.
	 */
	@Test
	void theRunGetsItsTurnLaterWhenTheDatabaseRefusesTheWriteOfTheTurn() {
		setThePlaces(1);
		String open = startARunWithAnOpenRequestTo(TICKETS);
		String run = start(aRequestTo(ORDERS));
		assertWaits(run);

		StoredRuns.refuseEachWrite(mongo, true);
		try {
			setThePlaces(2);
			await().during(Duration.ofSeconds(6))
				.atMost(Duration.ofSeconds(8))
				.untilAsserted(() -> assertThat(jobMessages.runs()).as("the runs with a turn").containsExactly(open));
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		assertCompletes(run);
		assertThat(jobMessages.runs()).as("the runs with a turn").containsExactly(open, run);
	}

	/** The run before it keeps its place, because its engine has it already. */
	@Test
	void theRunFailsAtOnceWhenTheSettingsHaveABrokerHostAndNoPlaceIsFree() throws JSONException {
		setThePlaces(1);
		String open = startARunWithAnOpenRequestTo(TICKETS);
		SettingsRequests.set(mvc, "broker.host", "\"rabbit.internal\"");

		String run = start(aRequestTo(ORDERS));

		RunAssertions.assertFailed(RunRequests.awaitTheEnd(mvc, run), """
				[ { "code": "transport-not-available" } ]
				""");
		assertThat(jobMessages.runs()).as("the runs with a job message").containsExactly(open);
		assertThat(read(open)).as("the run in the place").containsEntry("state", "running");
		external.release();
		assertCompletes(open);
	}

	/**
	 * A run that waits for the script engine keeps its opened job message, and core has no other limit for this memory. With 3
	 * places, the engine has 3 job messages, and the other 2 runs have none.
	 */
	@Test
	void theEngineGetsNoMoreJobMessagesThanPlacesWhenEachRunWaitsForTheScriptEngine() {
		setThePlaces(3);
		scripts.hold();

		List<String> runs = List.of(start(aScript()), start(aScript()), start(aScript()), start(aScript()),
				start(aScript()));

		awaitTheRunsAtTheScriptEngine(3);
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.all()).as("the job messages").hasSize(3));
		scripts.letGo();
		assertThat(runs).allSatisfy(this::assertCompletes);
	}

	private void setThePlaces(int number) {
		SettingsRequests.set(mvc, MAX_PARALLEL, String.valueOf(number));
	}

	/** The run waits without a turn: no engine has it, and core did not read its workflow for it. */
	private void assertWaits(String run) {
		await().during(TIME_OF_A_WRONG_TURN).atMost(LONGEST_WAIT).untilAsserted(() -> {
			Map<String, Object> waiting = read(run);
			assertThat(waiting).as("the run without a place")
				.containsEntry("state", "waiting")
				.containsEntry("startedAt", null);
			assertThat(((Map<?, ?>) waiting.get("workflow")).get("revision")).as("the revision number").isNull();
			assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero();
		});
	}

	/** The run comes to its usual end, and the engine got it 1 time. */
	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run").containsEntry("state", "completed");
		assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isEqualTo(1L);
	}

	private void assertFailsWith(String run, String code) {
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		assertThat(failed).as("the run with the error %s", code).containsEntry("state", "failed");
		assertThat(RunAssertions.singleErrorOf(failed)).as("the error of the run").containsEntry("code", code);
	}

	private void awaitTheRequests(String... paths) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(pathsOfTheRequests()).as("the requests to the external system")
				.containsExactlyInAnyOrder(paths));
	}

	private void awaitAHeldJobMessage() {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.held()).as("the held job messages").isEqualTo(1));
	}

	private void awaitTheRunsAtTheScriptEngine(int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(scripts.waiting()).as("the runs that wait for the script engine")
				.isEqualTo(number));
	}

	private static List<String> pathsOfTheRequests() {
		return external.server().getAllServeEvents().stream().map(event -> event.getRequest().getUrl()).toList();
	}

	private long numberOfTheOpenRuns() {
		return mongo.getCollection(StoredRuns.COLLECTION)
			.countDocuments(new Document("state", new Document("$in", List.of("waiting", "running"))));
	}

	/** Changes the next job message only. The transport gets each later one as it is. */
	private void changeTheFirstJobMessage(UnaryOperator<byte[]> change) {
		AtomicBoolean isLater = new AtomicBoolean();
		jobMessages.changeEach(jobMessage -> isLater.getAndSet(true) ? jobMessage : change.apply(jobMessage));
	}

	/** The run has the only request to the path, and the external system holds its answer. */
	private String startARunWithAnOpenRequestTo(String path) {
		external.holdAnswersTo(path);
		String run = start(aRequestTo(path));
		awaitTheRequests(path);
		return run;
	}

	/** The latest start time of this run is 1 minute after its start. Each later run has the default of 60 minutes. */
	private String startWithALongestWaitOf1Minute(String workflow) {
		SettingsRequests.set(mvc, MAX_WAIT, "1");
		String run = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), make(workflow));
		SettingsRequests.set(mvc, MAX_WAIT, "null");
		return run;
	}

	/** The start is 1 second after the last one, so the earlier runs start first. */
	private String startALaterRun(String workflow) {
		CLOCK.advance(Duration.ofSeconds(1));
		return start(workflow);
	}

	private String startAt(String time, String workflow) {
		CLOCK.set(Instant.parse(time));
		return start(workflow);
	}

	/** Makes the workflow of the owner, and the owner starts it. Gives the run ID. */
	private String start(String workflow) {
		return startByKey(make(workflow));
	}

	private String startByKey(String key) {
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), key));
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(String workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private Map<String, Object> read(String run) {
		return RunRequests.readAsTheDefaultAdmin(mvc, run);
	}

	/** A workflow with 1 raw request to the path and with a workflow name of its own. */
	private static String aRequestTo(String path) {
		return aWorkflowWith("""
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), path));
	}

	/** A workflow with 1 script and with a workflow name of its own. It sends no request. */
	private static String aScript() {
		return WorkflowFixture.withNodes(A_SCRIPT).put("name", "Count " + UUID.randomUUID()).toString();
	}

	private static String aWorkflowWith(String request) {
		return WorkflowFixture.withNode("request_1", request).put("name", "Sync " + UUID.randomUUID()).toString();
	}

	/** Puts the record of the job messages before the engine, and the hold of the scripts before the script engine. */
	@TestConfiguration(proxyBeanMethods = false)
	static class HoldTheEngine {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

		@Bean
		static HeldScriptEngine heldScriptEngine() {
			return new HeldScriptEngine();
		}

	}

}
