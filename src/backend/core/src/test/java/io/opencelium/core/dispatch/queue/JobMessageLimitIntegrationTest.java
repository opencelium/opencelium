package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.UnaryOperator;

import org.bson.Document;
import org.json.JSONException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.JobMessageChanges;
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

import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The 2 limits of the size of the job messages, with workflows that hold a large text. 1 MB is 1,048,576 bytes.
 * <ul>
 * <li>{@code runs.max-job-message-size-mb} limits the bytes of 1 job message as the transport gets them, after the
 * compression. A run above it fails with {@code job-message-too-large}.</li>
 * <li>{@code runs.max-waiting-size-mb} limits the job messages of all waiting runs together. A run without space fails
 * with {@code too-many-waiting}. A run has no part in the sum when it does not wait any more, and when the engine of
 * core never got its job message.</li>
 * </ul>
 * The message of the 2 errors names the setting and the limit. The engine gets no job message of a run that fails
 * because of a limit. A random text has 6 bits of information in each character, so its job message has approximately 3
 * bytes for 4 characters: the job messages of 2 large texts have less than 10 MB together, and those of 3 large texts
 * have more. The engine of core gets no usable bytes, if a test does not say it, so each run waits. The clock of the
 * application moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class JobMessageLimitIntegrationTest {

	private static final String MAX_JOB_MESSAGE_SIZE = "runs.max-job-message-size-mb";

	private static final String MAX_WAITING_SIZE = "runs.max-waiting-size-mb";

	private static final String JOB_MESSAGE_TOO_LARGE = """
			[ { "code": "job-message-too-large" } ]
			""";

	private static final String TOO_MANY_WAITING = """
			[ { "code": "too-many-waiting" } ]
			""";

	private static final String CHARACTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

	/** A random text near the largest size of a workflow. Its job message has approximately 3.5 MB. */
	private static final String LARGE_TEXT = randomText(4_900_000);

	/** The default of the setting {@code runs.max-wait-minutes}. */
	private static final Duration LONGEST_WAIT = Duration.ofMinutes(60);

	/** The engine examines a workflow of some megabytes in less than a second. */
	private static final Duration LONGEST_EXAMINATION = Duration.ofSeconds(10);

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, JobMessageLimitIntegrationTest.class, () -> dataDir);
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

	/** All tests use 1 core, so the clock goes after the latest start time of each run of another test. */
	@BeforeEach
	void endTheWaitOfEachEarlierRunAndRemoveTheSettings() {
		CLOCK.advance(Duration.ofDays(1));
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
		keepEachNewRunWaiting();
	}

	@ParameterizedTest(name = "{0} MB")
	@ValueSource(ints = { 1, 2 })
	void startGivesAFailedRunWithTheSettingKeyAndTheLimitWhenTheJobMessageIsAboveItsLimit(int limit)
			throws JSONException {
		String workflow = makeAWorkflow(LARGE_TEXT);
		SettingsRequests.set(mvc, MAX_JOB_MESSAGE_SIZE, String.valueOf(limit));

		MvcTestResult start = start(workflow);

		RunAssertions.assertFailed(start, JOB_MESSAGE_TOO_LARGE);
		assertMessageNames(start, "runs.max-job-message-size-mb", limit);
		assertThat(jobMessages.all()).as("the job messages that the engine gets").isEmpty();
		assertThat(read(start)).as("the run record of a later read").isEqualTo(WorkflowRequests.fieldsOf(start));
	}

	@Test
	void startGivesAWaitingRunWhenTheJobMessageIsJustBelowItsLimit() {
		String workflow = makeAWorkflow(randomText(1_350_000));
		SettingsRequests.set(mvc, MAX_JOB_MESSAGE_SIZE, "1");

		RunAssertions.assertWaiting(start(workflow));

		assertThat(jobMessages.single()).as("the job message").hasSizeBetween(1_000_001, 1_048_576);
	}

	/** The job message is just above 1 MB, and the default of the limit is 15 MB. */
	@Test
	void startAppliesTheNewLimitToLaterRunsOnlyWhenAnAdminMakesItSmaller() throws JSONException {
		String workflow = makeAWorkflow(randomText(1_400_000));
		MvcTestResult earlier = start(workflow);
		RunAssertions.assertWaiting(earlier);
		assertThat(jobMessages.single()).as("the job message").hasSizeBetween(1_048_577, 1_100_000);

		SettingsRequests.set(mvc, MAX_JOB_MESSAGE_SIZE, "1");

		RunAssertions.assertFailed(start(workflow), JOB_MESSAGE_TOO_LARGE);
		assertThat(read(earlier)).as("the earlier run").containsEntry("state", "waiting");
	}

	/** 3,000,000 equal characters compress to some kilobytes. */
	@Test
	void startGivesAWaitingRunWhenOnlyTheDataBeforeTheCompressionIsAboveTheLimit() {
		String workflow = makeAWorkflow("x".repeat(3_000_000));
		SettingsRequests.set(mvc, MAX_JOB_MESSAGE_SIZE, "1");

		RunAssertions.assertWaiting(start(workflow));
	}

	/** The failed run has no part in the sum, so a small job message still has space after it. */
	@Test
	void startGivesAFailedRunWithTooManyWaitingWhenTheWaitingRunsLeaveNoSpace() throws JSONException {
		String large = makeAWorkflow(LARGE_TEXT);
		String small = makeAWorkflow("New ticket");
		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "10");
		MvcTestResult first = start(large);
		MvcTestResult second = start(large);

		MvcTestResult third = start(large);

		RunAssertions.assertWaiting(first);
		RunAssertions.assertWaiting(second);
		RunAssertions.assertFailed(third, TOO_MANY_WAITING);
		assertMessageNames(third, "runs.max-waiting-size-mb", 10);
		assertThat(jobMessages.all()).as("the job messages that the engine gets").hasSize(2);
		assertThat(read(third)).as("the run record of a later read").isEqualTo(WorkflowRequests.fieldsOf(third));
		assertThat(read(first)).as("the first run").containsEntry("state", "waiting");
		RunAssertions.assertWaiting(start(small));
	}

	@Test
	void startGivesAWaitingRunWhenAnAdminMakesTheLimitOfTheWaitingRunsLarger() throws JSONException {
		String large = makeAWorkflow(LARGE_TEXT);
		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "10");
		RunAssertions.assertWaiting(start(large));
		RunAssertions.assertWaiting(start(large));
		RunAssertions.assertFailed(start(large), TOO_MANY_WAITING);

		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "20");

		RunAssertions.assertWaiting(start(large));
	}

	@Test
	void startGivesAWaitingRunWhenTheLatestStartTimeOfTheEarlierRunsIsThere() throws JSONException {
		String large = makeAWorkflow(LARGE_TEXT);
		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "10");
		RunAssertions.assertWaiting(start(large));
		RunAssertions.assertWaiting(start(large));
		CLOCK.advance(LONGEST_WAIT.minusMillis(1));
		RunAssertions.assertFailed(start(large), TOO_MANY_WAITING);

		CLOCK.advance(Duration.ofMillis(1));

		RunAssertions.assertWaiting(start(large));
	}

	@Test
	void startGivesAWaitingRunWhenTheEngineRefusedTheEarlierJobMessages() {
		String large = makeAWorkflow(LARGE_TEXT);
		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "10");
		jobMessages.changeEach(JobMessageChanges::changeTheSignature);
		assertThat(read(start(large))).as("the first run").containsEntry("state", "failed");
		assertThat(read(start(large))).as("the second run").containsEntry("state", "failed");
		keepEachNewRunWaiting();

		RunAssertions.assertWaiting(start(large));
	}

	/**
	 * The engine cannot send a request with the method {@code TRACE}, and it reports this a moment after the start. The
	 * space is free before a read shows the failed run.
	 */
	@Test
	void startGivesAWaitingRunWhenTheEngineFoundAMistakeInTheEarlierWorkflows() {
		ObjectNode incorrect = WorkflowFixture.withNodes(Map.of("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets" }
				""", "request_2", """
				{ "type": "request", "method": "TRACE", "url": "https://api.example.com/tickets" }
				"""));
		WorkflowFixture.setRequestBody(incorrect, "request_1", bodyWith(LARGE_TEXT));
		String incorrectWorkflow = make(incorrect.put("name", "Sync " + UUID.randomUUID()).toString());
		String large = makeAWorkflow(LARGE_TEXT);
		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "10");
		jobMessages.changeEach(UnaryOperator.identity());
		for (int number = 1; number <= 2; number++) {
			MvcTestResult start = start(incorrectWorkflow);
			RunAssertions.assertWaiting(start);
			await().atMost(LONGEST_EXAMINATION)
				.untilAsserted(() -> assertThat(read(start)).as("the run with the mistake")
					.containsEntry("state", "failed"));
		}
		keepEachNewRunWaiting();

		RunAssertions.assertWaiting(start(large));
	}

	/** The external system holds its answers, so the 2 earlier runs are open and do not wait any more. */
	@Test
	void startGivesAWaitingRunWhenTheFlowOfTheEarlierRunsStarted() {
		String large = makeAWorkflow(LARGE_TEXT);
		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "10");
		try (FakeExternalSystem external = new FakeExternalSystem()) {
			external.server().stubFor(post(urlPathEqualTo("/tickets")).willReturn(ok()));
			external.holdAnswers();
			String open = make(WorkflowFixture.withRequestBody("Sync " + UUID.randomUUID(), bodyWith(LARGE_TEXT))
				.replace("https://api.example.com", external.url()));
			jobMessages.changeEach(UnaryOperator.identity());
			for (int number = 1; number <= 2; number++) {
				MvcTestResult start = start(open);
				RunAssertions.assertWaiting(start);
				await().atMost(LONGEST_EXAMINATION)
					.untilAsserted(() -> assertThat(read(start)).as("the open run").containsEntry("state", "running"));
			}
			keepEachNewRunWaiting();

			RunAssertions.assertWaiting(start(large));
		}
	}

	/** The first start makes the collection of the run records, which must exist for the refusal. */
	@Test
	void startGivesAWaitingRunWhenTheDatabaseRefusedTheRunRecordsOfTheEarlierStarts() {
		String large = makeAWorkflow(LARGE_TEXT);
		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "10");
		RunAssertions.assertWaiting(start(makeAWorkflow("New ticket")));
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			LoginRequests.assertProblem(start(large), HttpStatus.INTERNAL_SERVER_ERROR, "start-failed");
			LoginRequests.assertProblem(start(large), HttpStatus.INTERNAL_SERVER_ERROR, "start-failed");
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		RunAssertions.assertWaiting(start(large));
	}

	@Test
	void startGivesAWaitingRunWhenTheEarlierRunsFailedBecauseOfABrokerHost() throws JSONException {
		String large = makeAWorkflow(LARGE_TEXT);
		SettingsRequests.set(mvc, MAX_WAITING_SIZE, "10");
		SettingsRequests.set(mvc, "broker.host", "\"rabbit.internal\"");
		for (int number = 1; number <= 2; number++) {
			RunAssertions.assertFailed(start(large), """
					[ { "code": "transport-not-available" } ]
					""");
		}

		SettingsRequests.set(mvc, "broker.host", "null");

		RunAssertions.assertWaiting(start(large));
	}

	/** The engine cannot open the bytes, and they name no run. So each run of a later start waits, and it sends no request. */
	private void keepEachNewRunWaiting() {
		jobMessages.changeEach(_ -> new byte[0]);
	}

	/** The message of the first error of the failed run has the setting key and the limit as a whole number. */
	private static void assertMessageNames(MvcTestResult start, String settingKey, int limit) {
		assertThat((String) RunAssertions.errorsOfAFailed(start).getFirst().get("message")).as("the message")
			.contains(settingKey)
			.containsPattern("(?<!\\d)" + limit + "(?!\\d)");
	}

	/** A text that is the same for each call and that no compression makes smaller than 6 bits for each character. */
	private static String randomText(int length) {
		Random random = new Random(7);
		StringBuilder text = new StringBuilder(length);
		for (int index = 0; index < length; index++) {
			text.append(CHARACTERS.charAt(random.nextInt(CHARACTERS.length())));
		}
		return text.toString();
	}

	private static String bodyWith(String text) {
		return "{ \"text\": \"" + text + "\" }";
	}

	/** Makes a workflow with the text in the body of its only raw request, and gives its key. */
	private String makeAWorkflow(String text) {
		return make(WorkflowFixture.withRequestBody("Sync " + UUID.randomUUID(), bodyWith(text)));
	}

	private String make(String workflow) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	private MvcTestResult start(String workflow) {
		return RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
	}

	/** The fields of the run record of the start, as a read of this moment gives them. */
	private Map<String, Object> read(MvcTestResult start) {
		MvcTestResult read = RunRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				RunRequests.runOf(start));
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	/** Puts the record of the job messages, and their changes, between core and the transport of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
