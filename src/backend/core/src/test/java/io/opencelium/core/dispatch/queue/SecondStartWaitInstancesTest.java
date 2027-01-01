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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.MongoRelay;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertDowntimeTooLong;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;

/**
 * The choice {@code wait} with 2 core instances: only 1 run of the workflow is open, whichever instance has it.
 * <ul>
 * <li>When both instances examine the run queue at the same moment, only 1 run of the workflow gets its turn.</li>
 * <li>A run waits for the open run of the other instance, also when its own instance has free places. A later run of another
 * workflow starts before it. After the end of the open run, 1 of the 2 instances starts the run, 5 seconds later or
 * earlier.</li>
 * <li>After a crash of the instance with the open run, this run is open until the end of the longest downtime of 24 hours.
 * From then on, the run shows {@code downtime-too-long}, and the other instance starts the next run.</li>
 * </ul>
 * Each test starts its core instances on the database of the test class. A crash takes the database away from an instance,
 * so the instance writes nothing after it, as a process that is gone. The application of the test class only takes requests
 * and reads: 2 runs of another workflow have its turns, so it starts no run of a test. The clock of all instances moves
 * only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SecondStartWaitInstancesTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	/** In this time, an instance examines the run queue again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/**
	 * After the end of the open run: 5 seconds until 1 of the 2 instances gives the next run its turn, and the time of this
	 * run on a slow computer.
	 */
	private static final Duration LONGEST_TIME_TO_THE_END_OF_THE_NEXT_RUN = Duration.ofSeconds(7);

	/** In this time, an instance would give a turn that it must not give. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	/** With this time for each answer, 2 runs that are open together send their requests between each other. */
	private static final int MILLISECONDS_OF_AN_ANSWER = 100;

	private static final int ROUNDS = 6;

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final MongoRelay RELAY = new MongoRelay();

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SecondStartWaitInstancesTest.class, () -> dataDir);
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

	/** Each instance that the test started. */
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
	void resetTheClockAndTheExternalSystem() {
		CLOCK.set(Instant.parse(START));
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent().withFixedDelay(MILLISECONDS_OF_AN_ANSWER)));
	}

	/** Without the waiting runs, the instances of the next test start only its own runs. */
	@AfterEach
	void removeTheWaitingRunsAndEndTheInstances() {
		mongo.getCollection(StoredRuns.COLLECTION)
			.deleteMany(new Document("state", "waiting").append("turnAt", null));
		external.release();
		RELAY.restore();
		assertAll("the end of the instances",
				instances.stream().map(instance -> () -> instance.application().close()));
	}

	/**
	 * In each round, no run of the workflow is open, and each instance gets a start at the same moment. So both of them examine
	 * the run queue together. A run sends 2 requests in sequence. When 2 runs are open together, the 2 requests of a run are
	 * not directly after each other.
	 */
	@Test
	void onlyOneRunOfTheWorkflowIsOpenAtATimeWhenTwoInstancesGetAStartAtTheSameMoment() {
		Instance first = startAnInstance();
		Instance second = startAnInstance();
		String workflow = aWorkflowWithWait();
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		List<String> runs = new ArrayList<>();

		for (int round = 0; round < ROUNDS; round++) {
			List<CompletableFuture<String>> starts = Stream.of(first, second)
				.map(instance -> CompletableFuture.supplyAsync(
						() -> RunRequests.runOf(RunRequests.start(instance.mvc(), sessionJwt, workflow)),
						Thread::startVirtualThread))
				.toList();
			List<String> ofTheRound = starts.stream().map(CompletableFuture::join).toList();
			assertThat(ofTheRound).allSatisfy(this::assertCompletes);
			runs.addAll(ofTheRound);
		}

		assertThat(pathsOfTheRequests()).as("the requests of the 12 runs in their sequence")
			.isEqualTo(Stream.generate(() -> List.of(TICKETS, OBJECTS)).limit(12).flatMap(List::stream).toList());
		assertThat(instances.stream().flatMap(instance -> instance.jobMessages().runs().stream()).toList())
			.as("the runs of the 2 instances")
			.containsExactlyInAnyOrderElementsOf(runs);
	}

	/**
	 * Each instance has 20 places, and only 1 of them has an open run. The 2 instances start before this run, because the
	 * external system holds its answer for a limited time only. So each of them can give the run its turn, and the test sends
	 * the later starts to the instance without it.
	 */
	@Test
	void aRunWaitsForTheOpenRunOfTheOtherInstanceWhenItsOwnInstanceHasAFreePlace() {
		Instance first = startAnInstance();
		Instance second = startAnInstance();
		String workflow = aWorkflowWithWait();
		String open = startARunWithAnOpenRequest(first, workflow);
		Instance withoutTheOpenRun = first.jobMessages().numberOf(open) == 0 ? first : second;
		assertThat(withoutTheOpenRun.jobMessages().numberOf(open)).as("the job messages of the open run").isZero();

		String next = startALaterRun(withoutTheOpenRun, workflow);
		assertCompletes(startALaterRun(withoutTheOpenRun, aWorkflowWithoutARequest()));

		assertWaits(next);
		assertThat(read(open)).as("the open run").containsEntry("state", "running");
		external.release();
		await().atMost(LONGEST_TIME_TO_THE_END_OF_THE_NEXT_RUN)
			.untilAsserted(() -> assertThat(read(next)).as("the next run").containsEntry("state", "completed"));
		assertCompletes(open);
	}

	/**
	 * The crash is directly after the start of the open run, so its last sign of life is from 02:00:00. The latest start time of
	 * the next run comes 1 hour after its start, so this start is 30 minutes before the end of the downtime. A later run of
	 * another workflow shows that the other instance examined the run queue before this end.
	 */
	@Test
	void theOtherInstanceStartsTheNextRunAfterTheLongestDowntimeWhenTheInstanceWithTheOpenRunCrashed() {
		Instance crashed = startAnInstance(
				LocalMongo.uriThrough(RELAY.port(), SecondStartWaitInstancesTest.class));
		String workflow = aWorkflowWithWait();
		String open = startARunWithAnOpenRequest(crashed, workflow);
		RELAY.cut();
		Instance other = startAnInstance();
		CLOCK.set(Instant.parse("2030-01-03T01:30:00Z"));
		String next = startALaterRun(other, workflow);

		CLOCK.set(Instant.parse("2030-01-03T01:59:59.999Z"));
		assertCompletes(start(other, aWorkflowWithoutARequest()));
		assertWaits(next);
		assertThat(read(open)).as("the run of the crashed instance before the 24 hours").containsEntry("state", "running");
		external.release();
		CLOCK.set(Instant.parse("2030-01-03T02:00:01Z"));

		assertCompletes(next);
		assertThat(read(next)).as("the next run").containsEntry("startedAt", "2030-01-03T02:00:01Z");
		assertThat(other.jobMessages().runs()).as("the runs of the other instance").contains(next).doesNotContain(open);
		Map<String, Object> ended = read(open);
		assertDowntimeTooLong(ended, "getTickets_1");
		assertThat(ended).as("the run of the crashed instance").containsEntry("endedAt", START);
	}

	private Instance startAnInstance() {
		return startAnInstance(LocalMongo.uriFor(SecondStartWaitInstancesTest.class));
	}

	/** Starts core on the data directory and the clock of this test class, with the URI of its database. */
	private Instance startAnInstance(String mongoUri) {
		RecordedJobMessages jobMessages = new RecordedJobMessages();
		ConfigurableApplicationContext application = CoreStartup.runAsAnInstance(CLOCK, dataDir, mongoUri, jobMessages);
		Instance instance = new Instance(application, CoreStartup.mvcOf(application), jobMessages);
		instances.add(instance);
		return instance;
	}

	/** The run waits without a turn: no engine has it. */
	private void assertWaits(String run) {
		await().during(TIME_OF_A_WRONG_TURN).atMost(LONGEST_WAIT).untilAsserted(() -> {
			assertThat(read(run)).as("the run during the open run of its workflow").containsEntry("state", "waiting");
			assertThat(instances).as("the instances")
				.allSatisfy(instance -> assertThat(instance.jobMessages().numberOf(run)).as("the job messages of the run")
					.isZero());
		});
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run").containsEntry("state", "completed");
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

	/** The external system holds its answer. The run record shows the open request, so a crash comes after this write. */
	private String startARunWithAnOpenRequest(Instance instance, String workflow) {
		external.holdAnswersTo(TICKETS);
		String run = start(instance, workflow);
		await().atMost(LONGEST_WAIT).untilAsserted(() -> {
			assertThat(pathsOfTheRequests()).as("the requests of the open run").containsExactly(TICKETS);
			assertThat(nodesOf(read(run)).get("getTickets_1")).as("the node with the open request")
				.containsEntry("state", "running");
		});
		return run;
	}

	/** The start is 1 second after the last one, so the earlier runs come first in the run queue. */
	private String startALaterRun(Instance instance, String workflow) {
		CLOCK.advance(Duration.ofSeconds(1));
		return start(instance, workflow);
	}

	/** The default admin of the setup starts the workflow through the instance. Gives the run ID. */
	private String start(Instance instance, String workflow) {
		return RunRequests
			.runOf(RunRequests.start(instance.mvc(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	private Map<String, Object> read(String run) {
		return RunRequests.readAsTheDefaultAdmin(mvc, run);
	}

	/** The workflow has a request to the tickets and then one to the objects, and the choice {@code wait}. */
	private String aWorkflowWithWait() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", aRequestTo(TICKETS));
		nodes.put("createCI_1", aRequestTo(OBJECTS));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		workflow.putObject("settings").put("secondStart", "wait");
		return make(workflow);
	}

	/** This workflow has no choice for the second start. A run of it is completed directly after its start. */
	private String aWorkflowWithoutARequest() {
		return make(WorkflowFixture.withoutARequest());
	}

	private static String aRequestTo(String path) {
		return """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), path);
	}

	/** Makes the workflow of the default admin, which core must keep, and gives its key. */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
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
