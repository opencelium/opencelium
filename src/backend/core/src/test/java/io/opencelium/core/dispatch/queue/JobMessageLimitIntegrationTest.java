package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The installation setting {@code runs.max-job-message-size-mb} limits the bytes of 1 job message as the transport gets
 * them, after the compression. 1 MB is 1,048,576 bytes. A run above the limit fails at its turn with
 * {@code job-message-too-large}, and the engine gets no job message of it. The message of the error names the setting and
 * the limit.
 * <p>
 * The workflows hold a large text. A random text has 6 bits of information in each character, so its job message has
 * approximately 3 bytes for 4 characters. The engine of core gets no usable bytes, so each other run waits. The clock of
 * the application moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class JobMessageLimitIntegrationTest {

	private static final String MAX_JOB_MESSAGE_SIZE = "runs.max-job-message-size-mb";

	private static final String JOB_MESSAGE_TOO_LARGE = """
			[ { "code": "job-message-too-large" } ]
			""";

	private static final String CHARACTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

	/** A random text near the largest size of a workflow. Its job message has approximately 3.5 MB. */
	private static final String LARGE_TEXT = randomText(4_900_000);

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

	/** All tests use 1 core, so the clock goes to a time at which no run of another test is open. */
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

		Map<String, Object> failed = startAndAwaitTheEnd(workflow);

		RunAssertions.assertFailed(failed, JOB_MESSAGE_TOO_LARGE);
		assertMessageNames(failed, "runs.max-job-message-size-mb", limit);
		assertThat(jobMessages.all()).as("the job messages that the engine gets").isEmpty();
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

		RunAssertions.assertFailed(startAndAwaitTheEnd(workflow), JOB_MESSAGE_TOO_LARGE);
		assertThat(read(earlier)).as("the earlier run").containsEntry("state", "waiting");
	}

	/** 3,000,000 equal characters compress to some kilobytes. */
	@Test
	void startGivesAWaitingRunWhenOnlyTheDataBeforeTheCompressionIsAboveTheLimit() {
		String workflow = makeAWorkflow("x".repeat(3_000_000));
		SettingsRequests.set(mvc, MAX_JOB_MESSAGE_SIZE, "1");

		RunAssertions.assertWaiting(start(workflow));

		assertThat(jobMessages.single()).as("the job message").hasSizeLessThan(1_048_576);
	}

	/** The engine cannot open the bytes, and they name no run. So each run of a later start waits, and it sends no request. */
	private void keepEachNewRunWaiting() {
		jobMessages.changeEach(_ -> new byte[0]);
	}

	/** The message of the first error of the failed run has the setting key and the limit as a whole number. */
	private static void assertMessageNames(Map<String, Object> failed, String settingKey, int limit) {
		assertThat((String) RunAssertions.errorsOfAFailed(failed).getFirst().get("message")).as("the message")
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

	private Map<String, Object> startAndAwaitTheEnd(String workflow) {
		return RunRequests.startAndAwaitTheEnd(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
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
