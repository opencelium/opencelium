package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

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
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertDowntimeTooLong;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The choice {@code skip} with 2 core instances: only 1 run of the workflow waits or is open, whichever instance has it.
 * <ul>
 * <li>When both instances get a start at the same moment, 1 of them gives a run, and the other one skips its start.</li>
 * <li>After a crash of the instance with the open run, this run is open until the end of the longest downtime of 24 hours.
 * Until then, each instance skips a start. From then on, a start gives a run, and the lost run shows
 * {@code downtime-too-long}.</li>
 * </ul>
 * The first instance is the application of the test class. The test class starts the second one on the same database, the
 * same data directory and the same clock. Each of them can give a run its turn, whichever instance got the start. The clock
 * moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SecondStartSkipInstancesTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	/** For the turn of a run, also in the other instance, and for its first request. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** Each round has 2 starts at the same moment. */
	private static final int ROUNDS = 10;

	private static final String TICKETS = "/tickets";

	private static FakeExternalSystem external;

	private static ConfigurableApplicationContext secondInstance;

	/** Each one sends its requests to 1 of the 2 instances. */
	private static List<MockMvcTester> instances;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SecondStartSkipInstancesTest.class, () -> dataDir);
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

	@BeforeAll
	static void startTheExternalSystemAndTheSecondInstance(@Autowired MockMvcTester mvc) {
		external = new FakeExternalSystem();
		secondInstance = CoreStartup.runAsAnInstance(CLOCK, dataDir,
				LocalMongo.uriFor(SecondStartSkipInstancesTest.class));
		instances = List.of(mvc, CoreStartup.mvcOf(secondInstance));
	}

	@AfterAll
	static void stopTheSecondInstanceAndTheExternalSystem() {
		secondInstance.close();
		external.close();
	}

	@BeforeEach
	void resetTheClockTheDataAndTheExternalSystem() {
		CLOCK.set(Instant.parse(START));
		StoredRuns.removeEach(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
	}

	/** So each open run comes to its end, and no waiting run starts during the next test. */
	@AfterEach
	void removeTheWaitingRunsAndReleaseTheAnswers() {
		StoredRuns.removeEachWithoutATurn(mongo);
		external.release();
	}

	/** The external system holds its answer, so the run of a round is open until both instances gave their response. */
	@Test
	void onlyOneInstanceGivesARunWhenBothGetAStartAtTheSameMoment() {
		String workflow = aWorkflowWithSkip();
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		for (int round = 0; round < ROUNDS; round++) {
			long before = StoredRuns.count(mongo);
			external.holdAnswersTo(TICKETS);

			List<MvcTestResult> starts = RunRequests.startAtTheSameMoment(instances, sessionJwt, workflow);

			String run = RunAssertions.runOfTheOnlyStart(starts);
			assertThat(StoredRuns.count(mongo)).as("the stored run records after the 2 starts").isEqualTo(before + 1);
			external.release();
			assertCompletes(run);
		}
	}

	/**
	 * The crash is during the first request of the run, so its last sign of life is from 02:00:00. The test takes the run
	 * record away from the process of the run, as a crash does, and no instance has the run then.
	 * <p>
	 * An instance without a free place does not look into its run queue. Each instance has 1 place here, and an open request
	 * uses it until the last start: the one of the lost run in 1 instance, and the one of another workflow in the other
	 * instance. So only the start itself can write the end of the lost run.
	 */
	@Test
	void eachInstanceSkipsAStartUntilTheEndOfTheLongestDowntimeWhenTheProcessOfTheOpenRunCrashed() {
		SettingsRequests.set(mvc, "runs.max-parallel", "1");
		String workflow = aWorkflowWithSkip();
		external.holdAnswersTo(TICKETS);
		String open = start(instances.getFirst(), workflow);
		awaitTheOpenRequestOf(open);
		awaitTheOpenRequestOf(start(instances.getLast(), aWorkflowWithSkip()));
		String lost = StoredRuns.loseTheProcessOf(mongo, open);

		CLOCK.set(Instant.parse("2030-01-03T01:59:59.999Z"));
		assertThat(instances).allSatisfy(instance -> assertGivesRunSkipped(instance, workflow));
		CLOCK.set(Instant.parse("2030-01-03T02:00:01Z"));
		String next = start(instances.getLast(), workflow);

		external.release();
		Map<String, Object> ended = read(lost);
		assertDowntimeTooLong(ended, "getTickets_1");
		assertThat(ended).as("the run of the crashed process").containsEntry("endedAt", START);
		assertCompletes(next);
	}

	private void assertGivesRunSkipped(MockMvcTester instance, String workflow) {
		long before = StoredRuns.count(mongo);

		MvcTestResult start = RunRequests.start(instance, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);

		RunAssertions.assertSkipped(start);
		assertThat(StoredRuns.count(mongo)).as("the stored run records after the skipped start").isEqualTo(before);
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run").containsEntry("state", "completed");
	}

	/** The run record shows the open request, so a crash comes after this write. */
	private void awaitTheOpenRequestOf(String run) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(nodesOf(read(run)).get("getTickets_1")).as("the node with the open request")
				.containsEntry("state", "running"));
	}

	/** The default admin of the setup starts the workflow through the instance, which must give a run. Gives the run ID. */
	private String start(MockMvcTester instance, String workflow) {
		return RunRequests
			.runOf(RunRequests.start(instance, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	private Map<String, Object> read(String run) {
		return RunRequests.readAsTheDefaultAdmin(mvc, run);
	}

	/** Makes the workflow of the default admin with a request to the tickets and then one to the objects. Gives its key. */
	private String aWorkflowWithSkip() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", aRequestTo(TICKETS));
		nodes.put("createCI_1", aRequestTo("/objects"));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes).put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", "skip");
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow.toString()));
	}

	private static String aRequestTo(String path) {
		return """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), path);
	}

}
