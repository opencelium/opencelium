package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.JobMessageChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The choice {@code wait} in the settings of a workflow: a run gets its turn when its workflow has no open run. A run is
 * open from its turn to its end state.
 * <ul>
 * <li>While a run of the workflow is open, a new run waits. It has no revision number, and the engine gets nothing of it. It
 * starts at once when the open run ends, and the run that waits longest starts first.</li>
 * <li>A run that waits for its own workflow uses no place, and it does not stop the later runs of other workflows.</li>
 * <li>Each end of the open run lets the next run start: a completed run, a failed run, a stop, and an end between the turn
 * and the start of the run.</li>
 * <li>The last saved version of the workflow has the choice that applies. After a change to {@code wait}, a new run also
 * waits for an open run of the time before the change. After a change to {@code parallel}, the waiting run starts. After a
 * change to {@code skip}, the runs that already wait follow {@code wait}.</li>
 * <li>Many ended runs in the database do not make a start or a turn slow: core does not read them. The same applies to a turn
 * when many runs wait for their own workflow. A start with the choice {@code skip} does not read the ended runs either.</li>
 * </ul>
 * Without a choice, 50 runs of 1 workflow are open together in {@link FiftyOpenRunsTest}. The external system answers the
 * request of the open run when the test permits it. The clock of the application stands at 02:00:00 and moves only when a
 * test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SecondStartWaitIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	/** In this time, core examines its run queue again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** Less than 3 intervals between the looks of core into its run queue without a start and without an end of a run. */
	private static final Duration LONGEST_TIME_OF_4_TURNS_AT_ONCE = Duration.ofSeconds(8);

	/** In this time, core would give a turn that it must not give. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	private static final int ENDED_RUNS = 2_000;

	/** 1 less than the most waiting runs of 1 workflow, 500. */
	private static final int WAITING_RUNS = 499;

	/** Far below {@link #ENDED_RUNS} and {@link #WAITING_RUNS}, and far above the runs that core needs in a test. */
	private static final int MOST_EXAMINED_RUNS = 100;

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String REPORTS = "/reports";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SecondStartWaitIntegrationTest.class, () -> dataDir);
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

	/** So no run of this test is open during the next one. */
	@AfterEach
	void letEachRunEnd() {
		mongo.getCollection(StoredRuns.COLLECTION)
			.deleteMany(new Document("state", "waiting").append("turnAt", null));
		external.release();
		jobMessages.letGo();
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(numberOfTheOpenRuns()).as("the open runs after the test").isZero());
	}

	/** The open run ends at 02:00:10. */
	@Test
	void startKeepsTheRunWaitingUntilTheOpenRunOfTheWorkflowEndsWhenTheWorkflowHasWait() {
		String workflow = make(aWorkflowWith("wait"));
		String open = startARunWithAnOpenRequest(workflow);

		String next = startALaterRun(workflow);

		assertWait(next);
		assertThat(pathsOfTheRequests()).as("the requests during the wait").containsExactly(TICKETS);
		assertThat(read(open)).as("the open run").containsEntry("state", "running");
		CLOCK.set(Instant.parse("2030-01-02T02:00:10Z"));
		external.release();
		assertCompletes(open);
		assertCompletes(next);
		assertThat(read(open)).as("the first run").containsEntry("endedAt", "2030-01-02T02:00:10Z");
		assertThat(read(next)).as("the next run").containsEntry("startedAt", "2030-01-02T02:00:10Z");
		assertThat(pathsOfTheRequests()).as("the requests of the 2 runs in their sequence")
			.containsExactly(TICKETS, OBJECTS, TICKETS, OBJECTS);
	}

	/**
	 * Core has 2 places, and the open run uses the first one. So a waiting run that keeps the second place for itself would
	 * stop the runs of the other workflow. The second one of these starts after the first one ended.
	 */
	@ParameterizedTest(name = "the other workflow has {0}")
	@ValueSource(strings = { "parallel", "wait" })
	void aLaterRunOfAnotherWorkflowStartsBeforeTheRunsThatWaitForTheirOwnWorkflow(String choiceOfTheOther) {
		SettingsRequests.set(mvc, "runs.max-parallel", "2");
		String workflow = make(aWorkflowWith("wait"));
		String open = startARunWithAnOpenRequest(workflow);
		List<String> waiting = List.of(startALaterRun(workflow), startALaterRun(workflow), startALaterRun(workflow));
		String another = make(aRequestToTheReports(choiceOfTheOther));

		String later = startALaterRun(another);
		assertCompletes(later);
		String last = startALaterRun(another);
		assertCompletes(last);

		assertWait(waiting.toArray(String[]::new));
		assertThat(jobMessages.runs()).as("the runs with a turn").containsExactly(open, later, last);
		external.release();
		assertThat(waiting).allSatisfy(this::assertCompletes);
	}

	/**
	 * The runs start to wait 1 second after each other. Then each of them waits for the end of the run before it, and each end
	 * must give the next turn at once. So the 4 runs need less than 1 second together, and a slow computer needs some seconds.
	 * When core only examines its run queue at its interval, there are 3 full intervals between the first and the fourth turn,
	 * and the last run ends after more than 8 seconds.
	 */
	@Test
	void theWaitingRunsStartAtOnceAndOneAfterTheOtherInTheirSequenceWhenTheOpenRunEnds() {
		String workflow = make(aWorkflowWith("wait"));
		String open = startARunWithAnOpenRequest(workflow);
		String oldest = startALaterRun(workflow);
		String second = startALaterRun(workflow);
		String third = startALaterRun(workflow);
		String youngest = startALaterRun(workflow);
		assertWait(oldest, second, third, youngest);

		external.release();

		await().atMost(LONGEST_TIME_OF_4_TURNS_AT_ONCE)
			.untilAsserted(() -> assertThat(read(youngest)).as("the last run").containsEntry("state", "completed"));
		assertThat(jobMessages.runs()).as("the runs in the order of their turns")
			.containsExactly(open, oldest, second, third, youngest);
		assertThat(pathsOfTheRequests()).as("the requests of 5 runs, of which only 1 is open at a time")
			.containsExactly(TICKETS, OBJECTS, TICKETS, OBJECTS, TICKETS, OBJECTS, TICKETS, OBJECTS, TICKETS, OBJECTS);
	}

	/** The external system answers only the request of the first run with an error. */
	@Test
	void theNextRunStartsWhenTheOpenRunOfTheWorkflowFails() {
		external.server().stubFor(any(urlPathEqualTo(TICKETS)).willReturn(aResponse().withStatus(404)));
		String workflow = make(aWorkflowWith("wait"));
		String failing = startARunWithAnOpenRequest(workflow);
		external.server().stubFor(any(urlPathEqualTo(TICKETS)).willReturn(noContent()));
		String next = startALaterRun(workflow);
		assertWait(next);

		external.release();

		assertFailsWith(failing, "status-code");
		assertCompletes(next);
	}

	/** The stop interrupts no open request, so the run is open until its answer. */
	@Test
	void theNextRunStartsWhenAnOpenCeliumUserStopsTheOpenRunOfTheWorkflow() {
		String workflow = make(aWorkflowWith("wait"));
		String stopped = startARunWithAnOpenRequest(workflow);
		String next = startALaterRun(workflow);

		assertThat(RunRequests.stop(mvc, owner.sessionJwt(), stopped)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.stops()).as("the stops that the engine got").contains(stopped));
		assertWait(next);
		external.release();

		assertThat(RunRequests.awaitTheEnd(mvc, stopped)).as("the stopped run").containsEntry("state", "stopped");
		assertCompletes(next);
	}

	/**
	 * The transport holds the job message of the first run, so this run is open and it did not start. Then the run ends without
	 * a start. The latest start time of the first run is 02:01:00.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("endsBeforeTheStart")
	void theNextRunStartsWhenTheOpenRunOfTheWorkflowEndsBetweenItsTurnAndItsStart(String code,
			UnaryOperator<byte[]> change) {
		String workflow = make(aWorkflowWith("wait"));
		jobMessages.hold();
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "1");
		String failing = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow);
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "null");
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.held()).as("the held job messages").isEqualTo(1));
		CLOCK.advance(Duration.ofSeconds(1));
		String next = RunRequests.startDuringAHold(mvc, jobMessages, owner.sessionJwt(), workflow);
		assertWait(next);

		changeTheFirstJobMessage(change);
		jobMessages.letGo();

		assertFailsWith(failing, code);
		assertCompletes(next);
	}

	static Stream<Arguments> endsBeforeTheStart() {
		UnaryOperator<byte[]> theEngineRefusesIt = JobMessageChanges::changeTheSignature;
		UnaryOperator<byte[]> theTransportThrows = _ -> {
			throw new IllegalStateException("The transport has a defect.");
		};
		UnaryOperator<byte[]> theEngineGetsItTooLate = jobMessage -> {
			CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
			return jobMessage;
		};
		return Stream.of(arguments("job-message-refused", theEngineRefusesIt),
				arguments("internal-error", theTransportThrows), arguments("start-too-late", theEngineGetsItTooLate));
	}

	/** At its turn, the open run had the choice {@code parallel}. */
	@Test
	void startKeepsTheRunWaitingForAnEarlierOpenRunWhenTheWorkflowChangedToWait() {
		String workflow = make(aWorkflowWith("parallel"));
		String open = startARunWithAnOpenRequest(workflow);

		changeTheChoice(workflow, "wait");
		String next = startALaterRun(workflow);

		assertWait(next);
		external.release();
		assertCompletes(open);
		assertCompletes(next);
	}

	@Test
	void theWaitingRunStartsDuringTheOpenRunWhenTheWorkflowChangesToParallel() {
		String workflow = make(aWorkflowWith("wait"));
		String open = startARunWithAnOpenRequest(workflow);
		String next = startALaterRun(workflow);
		assertWait(next);

		changeTheChoice(workflow, "parallel");

		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(pathsOfTheRequests()).as("the open requests of the 2 runs")
				.containsExactly(TICKETS, TICKETS));
		assertThat(read(open)).as("the first run").containsEntry("state", "running");
		external.release();
		assertCompletes(next);
		assertThat(((Map<?, ?>) read(next).get("workflow")).get("revision")).as("the revision number of the next run")
			.isEqualTo(2);
	}

	/** The later run of another workflow shows that core examined the waiting runs after the change. */
	@Test
	void theWaitingRunsStartOneAfterTheOtherWhenTheWorkflowChangesToSkip() {
		String workflow = make(aWorkflowWith("wait"));
		startARunWithAnOpenRequest(workflow);
		String oldest = startALaterRun(workflow);
		String youngest = startALaterRun(workflow);

		changeTheChoice(workflow, "skip");
		assertCompletes(startALaterRun(make(aWorkflowWithoutARequest())));

		assertWait(oldest, youngest);
		external.release();
		assertCompletes(oldest);
		assertCompletes(youngest);
		assertThat(pathsOfTheRequests()).as("the requests of 3 runs, of which only 1 is open at a time")
			.containsExactly(TICKETS, OBJECTS, TICKETS, OBJECTS, TICKETS, OBJECTS);
	}

	/**
	 * The database records each operation on the run records, with the number of the run records that it read. A start counts
	 * the waiting runs, and the look into the run queue leaves out the workflow with the open run. The later run of another
	 * workflow gets its turn, so the look came to its end.
	 */
	@Test
	void aStartAndItsTurnReadNoEndedRunsWhenTheWorkflowHasThousandsOfThem() {
		String workflow = make(aWorkflowWith("wait"));
		String ended = start(workflow);
		assertCompletes(ended);
		StoredRuns.keepCopies(mongo, ended, ENDED_RUNS);
		startARunWithAnOpenRequest(workflow);
		String another = make(aWorkflowWithoutARequest());
		List<String> waiting = new ArrayList<>();

		List<Document> operations = operationsOnTheRunRecordsDuring(() -> {
			waiting.add(startALaterRun(workflow));
			assertCompletes(startALaterRun(another));
		});

		assertThat(operations).as("the operations on the run records").isNotEmpty()
			.allSatisfy(operation -> assertThat(examinedBy(operation))
				.as("the run records that the database read for %s", operation.toJson())
				.isLessThan(MOST_EXAMINED_RUNS));
		assertWait(waiting.getFirst());
	}

	/** The first start gives a run. The second one is during this open run, so core skips it. */
	@Test
	void aStartReadsNoEndedRunsWhenTheWorkflowHasSkipAndThousandsOfThem() {
		String workflow = make(aWorkflowWith("skip"));
		String ended = start(workflow);
		assertCompletes(ended);
		StoredRuns.keepCopies(mongo, ended, ENDED_RUNS);

		List<Document> operations = operationsOnTheRunRecordsDuring(() -> {
			startARunWithAnOpenRequest(workflow);
			RunAssertions.assertSkipped(RunRequests.start(mvc, owner.sessionJwt(), workflow));
		});

		assertThat(operations).as("the operations on the run records").isNotEmpty()
			.allSatisfy(operation -> assertThat(examinedBy(operation))
				.as("the run records that the database read for %s", operation.toJson())
				.isLessThan(MOST_EXAMINED_RUNS));
	}

	/**
	 * Each waiting run of the workflow with the open run is older than the run of the other workflow. This run waits for the
	 * second place, and core gets this place only when all runs wait. So the database records the looks into the run queue, and
	 * no start with its counts of the waiting runs.
	 * <p>
	 * The test adds up what the database read for the operations that found or changed a run. So neither 1 look can read each
	 * waiting run, nor many looks 1 run each. The database can still examine the index entry of each waiting run.
	 */
	@Test
	void aLaterRunOfAnotherWorkflowGetsItsTurnWithoutAReadOfEachWaitingRunWhen499RunsWaitForTheirOwnWorkflow() {
		SettingsRequests.set(mvc, "runs.max-parallel", "1");
		String workflow = make(aWorkflowWith("wait"));
		String open = startARunWithAnOpenRequest(workflow);
		String oldest = startALaterRun(workflow);
		StoredRuns.keepCopies(mongo, oldest, WAITING_RUNS - 1);
		String later = startALaterRun(make(aWorkflowWithoutARequest()));
		assertWait(oldest, later);

		List<Document> operations = operationsOnTheRunRecordsDuring(() -> {
			SettingsRequests.set(mvc, "runs.max-parallel", "2");
			await().atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(jobMessages.runs()).as("the runs with a turn").containsExactly(open, later));
		});

		assertThat(operations).filteredOn(SecondStartWaitIntegrationTest::foundOrChangedARun)
			.as("the operations that found or changed a run")
			.isNotEmpty()
			.satisfies(found -> assertThat(
					found.stream().mapToInt(SecondStartWaitIntegrationTest::examinedBy).sum())
				.as("the run records that the database read for %s", found)
				.isLessThan(MOST_EXAMINED_RUNS));
		assertCompletes(later);
		assertWait(oldest);
	}

	/**
	 * Gives each operation of the database on the run records during the steps that could read a run record. The database keeps
	 * the record of its operations in the collection {@code system.profile}.
	 */
	private List<Document> operationsOnTheRunRecordsDuring(Runnable steps) {
		mongo.getCollection("system.profile").drop();
		recordTheOperations(true);
		try {
			steps.run();
		}
		finally {
			recordTheOperations(false);
		}
		return mongo.getCollection("system.profile")
			.find(new Document("ns", mongo.getDb().getName() + "." + StoredRuns.COLLECTION)
				.append("docsExamined", new Document("$exists", true)))
			.projection(new Document("_id", 0).append("command", 1)
				.append("planSummary", 1)
				.append("docsExamined", 1)
				.append("nreturned", 1)
				.append("nModified", 1))
			.into(new ArrayList<>());
	}

	private void recordTheOperations(boolean record) {
		mongo.getDb().runCommand(new Document("profile", record ? 2 : 0));
	}

	private static int examinedBy(Document operation) {
		return operation.get("docsExamined", Number.class).intValue();
	}

	private static boolean foundOrChangedARun(Document operation) {
		return Stream.of("nreturned", "nModified")
			.anyMatch(field -> operation.get(field) instanceof Number runs && runs.intValue() > 0);
	}

	/** The runs wait without a turn: no engine has them, and core did not read their workflow for them. */
	private void assertWait(String... runs) {
		await().during(TIME_OF_A_WRONG_TURN).atMost(LONGEST_WAIT).untilAsserted(() -> assertThat(runs).allSatisfy(run -> {
			Map<String, Object> waiting = read(run);
			assertThat(waiting).as("the run during the open run of its workflow")
				.containsEntry("state", "waiting")
				.containsEntry("startedAt", null);
			assertThat(((Map<?, ?>) waiting.get("workflow")).get("revision")).as("the revision number").isNull();
			assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero();
		}));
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

	/** The paths in the sequence of the requests. */
	private static List<String> pathsOfTheRequests() {
		return external.server()
			.getAllServeEvents()
			.reversed()
			.stream()
			.map(event -> event.getRequest().getUrl())
			.toList();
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

	/** The external system holds its answers to the tickets, and the request of this run is the first one. */
	private String startARunWithAnOpenRequest(String workflow) {
		external.server().resetRequests();
		external.holdAnswersTo(TICKETS);
		String run = start(workflow);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(pathsOfTheRequests()).as("the requests of the open run")
				.containsExactly(TICKETS));
		return run;
	}

	/** The start is 1 second after the last one, so the earlier runs come first in the run queue. */
	private String startALaterRun(String workflow) {
		CLOCK.advance(Duration.ofSeconds(1));
		return start(workflow);
	}

	/** The owner starts the workflow. Gives the run ID. */
	private String start(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	/** The first change of the workflow, which must have a choice already. */
	private void changeTheChoice(String workflow, String secondStart) {
		assertThat(WorkflowRequests.patch(mvc, owner.sessionJwt(), workflow, "\"1\"", """
				[ { "op": "replace", "path": "/settings/secondStart", "value": "%s" } ]
				""".formatted(secondStart))).as("the change of the workflow").hasStatusOk();
	}

	private Map<String, Object> read(String run) {
		return RunRequests.readAsTheDefaultAdmin(mvc, run);
	}

	/** A workflow with a request to the tickets and then one to the objects, and with a choice for the second start. */
	private static ObjectNode aWorkflowWith(String secondStart) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", aRequestTo(TICKETS));
		nodes.put("createCI_1", aRequestTo(OBJECTS));
		return withTheChoice(WorkflowFixture.withNodes(nodes), secondStart);
	}

	private static ObjectNode aRequestToTheReports(String secondStart) {
		return withTheChoice(WorkflowFixture.withNode("sendReport_1", aRequestTo(REPORTS)), secondStart);
	}

	/** This workflow has no choice for the second start. */
	private static ObjectNode aWorkflowWithoutARequest() {
		return WorkflowFixture.withoutARequest();
	}

	private static String aRequestTo(String path) {
		return """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), path);
	}

	private static ObjectNode withTheChoice(ObjectNode workflow, String secondStart) {
		workflow.putObject("settings").put("secondStart", secondStart);
		return workflow;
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
