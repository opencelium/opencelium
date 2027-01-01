package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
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
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;

/**
 * The waiting runs are in the database. So they stay when core ends, and each core instance can start them.
 * <ul>
 * <li>After a restart, core starts each waiting run 1 time, and the run that waits longest starts first. A run keeps its
 * latest start time. After this time, the run shows {@code start-too-late}, also when it got no free place between the
 * restart and this time. A run that somebody stopped before the restart does not start.</li>
 * <li>An instance that ends as planned gives no turn. It waits for the runs in their turn, but 10 seconds at the longest: no
 * engine has these runs yet, and the next step of the end stops the runs of the engine.</li>
 * <li>2 instances start each run 1 time. Each of them has its own places, so with 1 place in the setting they execute 2 runs
 * at the same time. A run gets the free place of the other instance 5 seconds later at the latest.</li>
 * </ul>
 * Each test starts its core instances on the database of the test class. A restart is a new instance after the end of the
 * earlier one. The application of the test class only takes requests and reads: 2 runs of another workflow have its turns, so
 * it starts no run of a test. The clock of all instances moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunQueueInstancesTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	private static final String MAX_PARALLEL = "runs.max-parallel";

	private static final String MAX_WAIT = "runs.max-wait-minutes";

	/** In this time, an instance examines the run queue again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** 5 seconds until the other instance examines the run queue, and the time of a turn on a slow computer. */
	private static final Duration LONGEST_WAY_TO_THE_OTHER_INSTANCE = Duration.ofSeconds(7);

	/** In this time, an instance would give a turn that it must not give. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	/** In real time, for the end of an application context whose open runs end. */
	private static final Duration LONGEST_CLOSE = Duration.ofSeconds(25);

	/** In real time: 10 seconds for the turn that does not end, and the other steps of the end of an application context. */
	private static final Duration LONGEST_CLOSE_DURING_A_TURN = Duration.ofSeconds(16);

	private static final String TICKETS = "/tickets";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunQueueInstancesTest.class, () -> dataDir);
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

	/** Each instance that the test started, also after its end. */
	private final List<Instance> instances = new ArrayList<>();

	@BeforeAll
	static void startTheExternalSystemAndHoldTheTurnsOfTheApplication(@Autowired MockMvcTester mvc,
			@Autowired RecordedJobMessages jobMessages) {
		external = new FakeExternalSystem();
		RunRequests.holdTheTurns(mvc, jobMessages);
	}

	@AfterAll
	static void letTheTurnsGoAndStopTheExternalSystem(@Autowired RecordedJobMessages jobMessages) {
		jobMessages.letGo();
		external.close();
	}

	@BeforeEach
	void resetTheClockTheSettingsAndTheExternalSystem() {
		CLOCK.set(Instant.parse(START));
		mongo.getCollection("settings").deleteMany(new Document());
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
	}

	/** Without the waiting runs, the instances of the next test start only its own runs. */
	@AfterEach
	void removeTheWaitingRunsAndEndTheInstances() {
		mongo.getCollection(StoredRuns.COLLECTION)
			.deleteMany(new Document("state", "waiting").append("turnAt", null));
		external.release();
		assertAll("the end of the instances", instances.stream().map(instance -> () -> {
			try {
				instance.jobMessages().letGo();
			}
			finally {
				instance.application().close();
			}
		}));
	}

	/**
	 * The instance has 1 place, and the run in this place ends during the planned stop. So the place is free then, and 3 runs
	 * wait. The restart is at 02:30:00.
	 */
	@Test
	void theNextInstanceStartsEachWaitingRun1TimeInTheSameSequenceWhenCoreStartsAgain() {
		setThePlaces(1);
		Instance before = startAnInstance();
		external.holdAnswersTo(TICKETS);
		String open = start(before, aWorkflowWithARequest());
		awaitTheOpenRequests(1);
		String workflow = aWorkflowWithoutARequest();
		String oldest = startAt("2030-01-02T02:00:01Z", before, workflow);
		String second = startAt("2030-01-02T02:00:02Z", before, workflow);
		String youngest = startAt("2030-01-02T02:00:03Z", before, workflow);
		List<Map<String, Object>> waiting = Stream.of(oldest, second, youngest).map(this::read).toList();
		assertThat(waiting).as("the runs before the planned stop")
			.allSatisfy(run -> assertThat(run).containsEntry("state", "waiting"));

		CompletableFuture<Void> close = close(before);
		assertStaysOpen(close);
		external.release();
		assertThat(close).as("the end of the instance").succeedsWithin(LONGEST_CLOSE);

		assertThat(before.jobMessages().runs()).as("the runs of the first instance").containsExactly(open);
		assertThat(Stream.of(oldest, second, youngest).map(this::read).toList()).as("the runs after the planned stop")
			.isEqualTo(waiting);
		CLOCK.set(Instant.parse("2030-01-02T02:30:00Z"));
		Instance after = startAnInstance();

		assertThat(waiting).allSatisfy(run -> assertThat(RunRequests.awaitTheEnd(mvc, (String) run.get("run")))
			.as("the run after the restart")
			.containsEntry("state", "completed")
			.containsEntry("requestedAt", run.get("requestedAt"))
			.containsEntry("startBefore", run.get("startBefore"))
			.containsEntry("startedAt", "2030-01-02T02:30:00Z"));
		assertThat(after.jobMessages().runs()).as("the runs of the next instance in the order of their turns")
			.containsExactly(oldest, second, youngest);
	}

	/** The run waits until 02:01:00, and core starts again at this time. The later run shows that core gives turns then. */
	@Test
	void theNextInstanceDoesNotStartARunAfterItsLatestStartTime() {
		String workflow = aWorkflowWithoutARequest();
		SettingsRequests.set(mvc, MAX_WAIT, "1");
		String late = startThroughTheApplication(workflow);
		SettingsRequests.set(mvc, MAX_WAIT, "null");
		String later = startThroughTheApplication(workflow);

		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
		Instance after = startAnInstance();

		assertThat(RunRequests.awaitTheEnd(mvc, later)).as("the later run").containsEntry("state", "completed");
		assertStaysTheOnlyRunOf(after, later);
		assertFailedWithStartTooLateAt("2030-01-02T02:01:00Z", late);
	}

	/**
	 * Core starts again at 02:00:30, and it has 1 place. The older run uses it until the latest start time of the other run,
	 * 02:01:01, and longer.
	 */
	@Test
	void theNextInstanceShowsStartTooLateWhenAWaitingRunGetsNoPlaceUntilItsLatestStartTime() {
		setThePlaces(1);
		external.holdAnswersTo(TICKETS);
		String older = startThroughTheApplication(aWorkflowWithARequest());
		CLOCK.set(Instant.parse("2030-01-02T02:00:01Z"));
		SettingsRequests.set(mvc, MAX_WAIT, "1");
		String late = startThroughTheApplication(aWorkflowWithoutARequest());
		CLOCK.set(Instant.parse("2030-01-02T02:00:30Z"));

		Instance after = startAnInstance();
		awaitTheOpenRequests(1);
		CLOCK.set(Instant.parse("2030-01-02T02:01:00.999Z"));
		assertThat(read(late)).as("the run before its latest start time").containsEntry("state", "waiting");
		CLOCK.set(Instant.parse("2030-01-02T02:01:01Z"));

		assertFailedWithStartTooLateAt("2030-01-02T02:01:01Z", late);
		external.release();
		assertThat(RunRequests.awaitTheEnd(mvc, older)).as("the older run").containsEntry("state", "completed");
		assertStaysTheOnlyRunOf(after, older);
		assertFailedWithStartTooLateAt("2030-01-02T02:01:01Z", late);
	}

	@Test
	void theNextInstanceDoesNotStartARunThatWasStoppedBeforeTheRestart() {
		String workflow = aWorkflowWithoutARequest();
		String stopped = startThroughTheApplication(workflow);
		String later = startThroughTheApplication(workflow);
		MvcTestResult stop = RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), stopped);
		assertThat(stop).as("the stop").hasStatus(HttpStatus.ACCEPTED);

		Instance after = startAnInstance();

		assertThat(RunRequests.awaitTheEnd(mvc, later)).as("the later run").containsEntry("state", "completed");
		assertStaysTheOnlyRunOf(after, later);
		assertThat(read(stopped)).as("the stopped run").isEqualTo(WorkflowRequests.fieldsOf(stop))
			.containsEntry("state", "stopped");
	}

	/**
	 * Each instance has 1 place. The 2 runs with a request start through the same instance, so the second one needs the place
	 * of the other instance. Then 10 more runs wait, and the 2 instances get a free place at the same time. So they try to
	 * start the same run, and only 1 of them can do it. At the end, each instance must have its place again: 2 more runs with
	 * a request are open at the same time.
	 */
	@Test
	void twoInstancesUseTheirOwnPlacesAndStartEachRun1Time() {
		setThePlaces(1);
		Instance first = startAnInstance();
		Instance second = startAnInstance();
		external.holdAnswersTo(TICKETS);
		String withARequest = aWorkflowWithARequest();
		String workflow = aWorkflowWithoutARequest();
		List<String> runs = new ArrayList<>();

		runs.add(start(first, withARequest));
		runs.add(start(first, withARequest));

		await().atMost(LONGEST_WAY_TO_THE_OTHER_INSTANCE)
			.untilAsserted(() -> external.server().verify(2, anyRequestedFor(urlPathEqualTo(TICKETS))));
		assertThat(first.jobMessages().runs()).as("the runs of the first instance").hasSize(1);
		assertThat(second.jobMessages().runs()).as("the runs of the second instance").hasSize(1);
		for (int number = 0; number < 5; number++) {
			runs.add(start(first, workflow));
			runs.add(start(second, workflow));
		}
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(runsWithAJobMessage()).as("the runs with a turn").hasSize(2));
		external.release();
		assertThat(runs).allSatisfy(run -> assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run")
			.containsEntry("state", "completed"));
		assertThat(runsWithAJobMessage()).as("the runs of the 2 instances").containsExactlyInAnyOrderElementsOf(runs);

		external.holdAnswersTo(TICKETS);
		List<String> last = List.of(start(first, withARequest), start(first, withARequest));

		await().atMost(LONGEST_WAY_TO_THE_OTHER_INSTANCE)
			.untilAsserted(() -> external.server().verify(4, anyRequestedFor(urlPathEqualTo(TICKETS))));
		assertThat(first.jobMessages().runs()).filteredOn(last::contains).as("the last run of the first instance")
			.hasSize(1);
		assertThat(second.jobMessages().runs()).filteredOn(last::contains).as("the last run of the second instance")
			.hasSize(1);
	}

	/** The transport holds the job messages of 2 runs during the planned stop. A third run waits. */
	@Test
	void anInstanceWaitsForTheRunsInTheirTurnAndGivesNoOtherTurnWhenItEnds() {
		Instance instance = startAnInstance();
		instance.jobMessages().hold();
		String workflow = aWorkflowWithoutARequest();
		List<String> inTheirTurn = List.of(start(instance, workflow), start(instance, workflow));
		awaitTheHeldJobMessages(instance, 2);
		String waiting = start(instance, workflow);

		CompletableFuture<Void> close = close(instance);
		assertStaysOpen(close);
		instance.jobMessages().letGo();
		assertThat(close).as("the end of the instance after the 2 turns").succeedsWithin(LONGEST_CLOSE);

		assertThat(inTheirTurn).allSatisfy(run -> assertThat(read(run).get("endedAt") != null
				|| DataDirectoryFiles.hold(dataDir, run)).as("the run ended, or the next start continues it").isTrue());
		assertThat(instance.jobMessages().runs()).as("the runs with a turn")
			.containsExactlyInAnyOrderElementsOf(inTheirTurn);
		assertThat(read(waiting)).as("the run without a turn").containsEntry("state", "waiting");
	}

	/** The transport never takes the job message, as with a database that does not answer during the turn. */
	@Test
	void anInstanceEndsAfter10SecondsWhenTheTurnOfARunDoesNotEnd() {
		Instance instance = startAnInstance();
		instance.jobMessages().hold();
		start(instance, aWorkflowWithoutARequest());
		awaitTheHeldJobMessages(instance, 1);

		CompletableFuture<Void> close = close(instance);

		await().atLeast(Duration.ofSeconds(9)).atMost(LONGEST_CLOSE_DURING_A_TURN).until(close::isDone);
		assertThat(close).as("the end of the instance").isCompleted();
	}

	private void setThePlaces(int number) {
		SettingsRequests.set(mvc, MAX_PARALLEL, String.valueOf(number));
	}

	/** Starts core on the database, the data directory and the clock of this test class. */
	private Instance startAnInstance() {
		RecordedJobMessages jobMessages = new RecordedJobMessages();
		ConfigurableApplicationContext application = CoreStartup.runAsAnInstance(CLOCK, dataDir,
				LocalMongo.uriFor(RunQueueInstancesTest.class), jobMessages);
		Instance instance = new Instance(application, CoreStartup.mvcOf(application), jobMessages);
		instances.add(instance);
		return instance;
	}

	private static CompletableFuture<Void> close(Instance instance) {
		return CompletableFuture.runAsync(instance.application()::close);
	}

	/** In real time. An instance that waits for no run ends in less than these 2 seconds. */
	private static void assertStaysOpen(CompletableFuture<Void> close) {
		await().during(Duration.ofSeconds(2))
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(close).as("the end of the instance during the open run").isNotDone());
	}

	private static void awaitTheOpenRequests(int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(number, anyRequestedFor(urlPathEqualTo(TICKETS))));
	}

	private static void awaitTheHeldJobMessages(Instance instance, int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(instance.jobMessages().held()).as("the held job messages")
				.isEqualTo(number));
	}

	private static void assertStaysTheOnlyRunOf(Instance instance, String run) {
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(instance.jobMessages().runs()).as("the runs of the instance after the restart")
				.containsExactly(run));
	}

	private void assertFailedWithStartTooLateAt(String latestStartTime, String run) {
		Map<String, Object> failed = read(run);
		assertThat(failed).as("the late run")
			.containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", latestStartTime);
		assertThat(RunAssertions.singleErrorOf(failed)).as("the error").containsEntry("code", "start-too-late");
	}

	/** The run of each job message of the instances of the test. A run with 2 job messages is there 2 times. */
	private List<String> runsWithAJobMessage() {
		return instances.stream().flatMap(instance -> instance.jobMessages().runs().stream()).toList();
	}

	/** The run waits, because no instance of the test exists yet and the application gives it no turn. */
	private String startThroughTheApplication(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	/** The default admin of the setup starts the workflow through the instance. Gives the run ID. */
	private String start(Instance instance, String workflow) {
		return RunRequests
			.runOf(RunRequests.start(instance.mvc(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	private String startAt(String time, Instance instance, String workflow) {
		CLOCK.set(Instant.parse(time));
		return start(instance, workflow);
	}

	private Map<String, Object> read(String run) {
		return RunRequests.readAsTheDefaultAdmin(mvc, run);
	}

	/** The workflow has 1 raw request, and the external system holds its answer when the test says it. */
	private String aWorkflowWithARequest() {
		return make(WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), TICKETS)).put("name", "Sync " + UUID.randomUUID()).toString());
	}

	/** A run of this workflow is completed directly after its start. */
	private String aWorkflowWithoutARequest() {
		return make(WorkflowFixture.withoutARequest().put("name", "Wait " + UUID.randomUUID()).toString());
	}

	/** Makes the workflow of the default admin, which core must keep, and gives its key. */
	private String make(String workflow) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	/**
	 * 1 core instance of a test.
	 *
	 * @param mvc         sends its requests to this instance
	 * @param jobMessages the job messages that the engine of this instance gets
	 */
	private record Instance(ConfigurableApplicationContext application, MockMvcTester mvc,
			RecordedJobMessages jobMessages) {
	}

	/** Puts the record of the job messages between core and the transport of the application of the test class. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
