package io.opencelium.core.dispatch.watch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * An open run fails with {@code run-too-long} after its longest run time:
 * <ul>
 * <li>The open request comes to its end, and the external system gets no later request. The run record shows the node with
 * this request as done and each later node as not started. The message of the error has the limit.</li>
 * <li>The time starts at {@code startedAt}, so a wait before the start does not count.</li>
 * <li>Without a choice in the workflow, the limit of the installation admin applies. An open run keeps the limit from its
 * start, also when the admin changes the setting later.</li>
 * </ul>
 * The run executes the 3 {@code request} nodes {@code getTickets_1}, {@code createCI_1} and {@code notify_1} in sequence,
 * and the external system holds an answer until the test releases it. The clock of the application moves only when a test
 * moves it, and each run is requested at 02:00:00. The default admin of the setup starts and reads each run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class LongestRunTimeIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/** The external system is in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/** 2 of these steps together are shorter than the 4 minutes after which core stops a run without a sign of life. */
	private static final Duration STEP_OF_THE_CLOCK = Duration.ofSeconds(110);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final String MAX_DURATION_HOURS = "runs.max-duration-hours";

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LongestRunTimeIntegrationTest.class, () -> dataDir);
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
	RecordedJobMessages jobMessages;

	/** The test asks it for its rounds, so that no step of the clock waits for the interval of its timer. */
	@Autowired
	RunWatch watch;

	/** The run that the test started. */
	private String started;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockTheSettingAndTheFakes() {
		CLOCK.set(START);
		SettingsRequests.set(mvc, MAX_DURATION_HOURS, "null");
		jobMessages.reset();
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711, "title": "Printer" }""")));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "id": 9001 }""").withStatus(201)));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
	}

	/** So the run sends no request during the next test, also after a failed test. */
	@AfterEach
	void endTheRun() {
		external.release();
		if (started != null) {
			RunRequests.awaitTheEnd(mvc, started);
		}
	}

	/** The longest run time is 40 seconds, and the first answer comes 41 seconds after the start. */
	@Test
	void readGivesRunTooLongWithTheLimitAndNoLaterNodeWhenTheLongestRunTimeEndsDuringARequest() {
		external.holdAnswersTo(TICKETS);
		String run = start(aWorkflowWithALongestRunTimeOf40Seconds());
		awaitTheRequestTo(TICKETS);
		CLOCK.set(Instant.parse("2030-01-02T02:00:41Z"));
		external.release();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);

		assertRunTooLong(failed);
		assertThat((String) singleErrorOf(failed).get("message")).as("the message").contains("40");
		assertThat(failed).as("the run record")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:00:41Z")
			.containsEntry("nodes", Map.of(
					"getTickets_1", Map.of("state", "done", "startedAt", "2030-01-02T02:00:00Z",
							"endedAt", "2030-01-02T02:00:41Z", "statusCode", 200),
					"createCI_1", NOT_STARTED, "notify_1", NOT_STARTED));
		assertNoRequestTo(OBJECTS);
		assertNoRequestTo(MESSAGES);
	}

	/**
	 * The job message needs 1 minute on its way to the engine, which is longer than the longest run time of 40 seconds. The
	 * run starts at 02:01:00, so its second request goes out at 02:01:39, and its third one does not go out at 02:01:41.
	 */
	@Test
	void readGivesRunTooLongOnly40SecondsAfterTheStartWhenTheRunWaitedLongerBeforeIt() {
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(OBJECTS);
		jobMessages.changeEach(jobMessage -> {
			CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
			return jobMessage;
		});
		String run = start(aWorkflowWithALongestRunTimeOf40Seconds());
		awaitTheRequestTo(TICKETS);
		CLOCK.set(Instant.parse("2030-01-02T02:01:39Z"));
		external.releaseAnswersTo(TICKETS);
		awaitTheRequestTo(OBJECTS);
		CLOCK.set(Instant.parse("2030-01-02T02:01:41Z"));
		external.releaseAnswersTo(OBJECTS);

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);

		assertRunTooLong(failed);
		assertThat(failed).as("the run record")
			.containsEntry("requestedAt", "2030-01-02T02:00:00Z")
			.containsEntry("startedAt", "2030-01-02T02:01:00Z");
		assertOnlyTheLastNodeDidNotStart(failed);
	}

	/** The admin limit is 1 hour at the start. The admin changes it to 2 hours while the run is open. */
	@Test
	void readGivesRunTooLongAfterTheAdminLimitOfTheStartWhenTheWorkflowHasNoChoice() {
		SettingsRequests.set(mvc, MAX_DURATION_HOURS, "1");
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(OBJECTS);
		String run = start(aWorkflow());
		awaitTheRequestTo(TICKETS);
		SettingsRequests.set(mvc, MAX_DURATION_HOURS, "2");
		moveTheClockTo(Instant.parse("2030-01-02T02:59:59Z"), run);
		external.releaseAnswersTo(TICKETS);
		awaitTheRequestTo(OBJECTS);
		CLOCK.set(Instant.parse("2030-01-02T03:00:01Z"));
		external.releaseAnswersTo(OBJECTS);

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);

		assertRunTooLong(failed);
		assertOnlyTheLastNodeDidNotStart(failed);
	}

	/** The run is failed, and its only error is one of the full run. */
	private static void assertRunTooLong(Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).as("the error of the run")
			.containsOnlyKeys("code", "message")
			.containsEntry("code", "run-too-long");
	}

	private static void assertOnlyTheLastNodeDidNotStart(Map<String, Object> run) {
		assertThat(nodesOf(run).get("getTickets_1")).as("the first node").containsEntry("state", "done");
		assertThat(nodesOf(run).get("createCI_1")).as("the second node").containsEntry("state", "done");
		assertThat(nodesOf(run)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertNoRequestTo(MESSAGES);
	}

	/**
	 * Moves the clock while the run is open. A run whose process wrote no sign of life for some minutes looks as after a
	 * crash, so the clock goes in steps, and each step waits for a sign of life that is not older than 1 minute.
	 */
	private void moveTheClockTo(Instant time, String run) {
		while (CLOCK.instant().isBefore(time)) {
			Instant next = CLOCK.instant().plus(STEP_OF_THE_CLOCK);
			CLOCK.set(next.isBefore(time) ? next : time);
			await().atMost(LONGEST_WAIT).pollInterval(Duration.ofMillis(10)).untilAsserted(() -> {
				watch.round();
				assertThat(StoredRuns.signOfLifeOf(mongo, run)).as("the sign of life in the run record")
					.isNotNull()
					.isAfterOrEqualTo(CLOCK.instant().minusSeconds(60));
			});
		}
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

	private String aWorkflowWithALongestRunTimeOf40Seconds() {
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.putObject("settings").put("maxDurationSeconds", 40);
		return make(workflow);
	}

	/** A workflow without the field {@code settings}. */
	private String aWorkflow() {
		return make(WorkflowFixture.withASequence());
	}

	/** Makes the workflow for the default admin, with a workflow name of its own, and gives its key. */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	private String start(String workflow) {
		started = RunRequests.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
		return started;
	}

	/** Stands between core and the engine, so that a test can move the clock on the way of the job message. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
