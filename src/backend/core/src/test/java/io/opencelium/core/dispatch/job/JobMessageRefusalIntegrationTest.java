package io.opencelium.core.dispatch.job;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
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

import io.opencelium.core.testsupport.JobMessageChanges;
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

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The transport changes a job message on its way to the engine of core. The engine refuses it, and the run record then
 * shows the state {@code failed}, the time of the refusal as the end of the run, and 1 error with the code
 * {@code job-message-refused}, which names no node. With the bytes of core without a change, the engine executes the run.
 * <p>
 * The changed bytes can name another run, because the run ID in them is readable. So a refusal changes only a run of the
 * tenant whose start gave the job message, and only while this run waits: a failed run keeps its error. A run of another
 * tenant, and a run ID that no run has, change nothing.
 * <p>
 * The clock of the application moves only when a test moves it. The default admin of the setup starts and reads each run,
 * and each request logs it in again, because a session JWT ends before the latest start time.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class JobMessageRefusalIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	/** The time at which the engine gets a changed job message, so that the end of the run is not the time of its start. */
	private static final Instant REFUSAL = Instant.parse("2030-01-02T02:05:00Z");

	private static final Instant LATEST_START_TIME = Instant.parse("2030-01-02T03:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, JobMessageRefusalIntegrationTest.class, () -> dataDir);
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

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("{ \"id\": 4711 }")));
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheTransport() {
		CLOCK.set(START);
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
	}

	@Test
	void readGivesTheCompletedRunWhenTheEngineGetsTheBytesOfCore() {
		String run = start(aWorkflow());

		assertThat(jobMessages.all()).as("the job messages of 1 run").hasSize(1);
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed")
			.containsEntry("errors", List.of());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changes")
	void readGivesTheFailedRunWithJobMessageRefusedWhenTheJobMessageIsChanged(UnaryOperator<byte[]> change) {
		changeEachAt(REFUSAL, change);

		String run = start(aWorkflow());

		Map<String, Object> refused = read(run);
		assertFailed(refused, "job-message-refused", "2030-01-02T02:05:00Z");
		CLOCK.set(LATEST_START_TIME);
		assertThat(read(run)).as("the run record after its latest start time").isEqualTo(refused);
	}

	static Stream<Named<UnaryOperator<byte[]>>> changes() {
		return Stream.of(Named.of("the format number is unknown", JobMessageChanges::changeTheFormatNumber),
				Named.of("1 byte of an encrypted part", JobMessageChanges::changeTheEncryptedPart),
				Named.of("1 byte of the signature", JobMessageChanges::changeTheSignature),
				Named.of("the last byte is missing", JobMessageChanges::cut),
				Named.of("the signature of another key", JobMessageChanges::signWithAnotherKey));
	}

	/** The second job message names the first run, which already failed. The second run then only waits. */
	@Test
	void readKeepsTheFailedRunWhenALaterJobMessageNamesIt() {
		String workflow = aWorkflow();
		changeEachAt(REFUSAL, JobMessageChanges::changeTheSignature);
		String first = start(workflow);
		Map<String, Object> failed = read(first);
		assertFailed(failed, "job-message-refused", "2030-01-02T02:05:00Z");
		changeEachAt(Instant.parse("2030-01-02T02:10:00Z"),
				jobMessage -> JobMessageChanges.nameAnotherRun(jobMessage, first));

		String second = start(workflow);

		assertThat(read(first)).as("the first run").isEqualTo(failed);
		assertThat(read(second)).as("the second run").containsEntry("state", "waiting");
	}

	/**
	 * The run of the other tenant waits, so only its tenant keeps it from the refusal. It waits because its job message has
	 * no bytes: the engine refuses it, and it cannot name the run.
	 */
	@Test
	void startChangesNoRunOfAnotherTenantWhenTheJobMessageNamesIt() {
		String workflow = aWorkflow();
		jobMessages.changeEach(_ -> new byte[0]);
		String other = start(workflow);
		StoredRuns.moveToAnotherTenant(mongo, other);
		Document waiting = storedRunOf(other);
		jobMessages.reset();
		changeEachAt(REFUSAL, jobMessage -> JobMessageChanges.nameAnotherRun(jobMessage, other));

		String run = start(workflow);

		assertThat(jobMessages.all()).as("the job messages of the second run").hasSize(1);
		assertThat(storedRunOf(other)).as("the stored run of the other tenant").isEqualTo(waiting);
		assertThat(read(run)).as("the run that started").containsEntry("state", "waiting");
	}

	/**
	 * The latest start time is 1 minute after the start here. The run had its turn before this time, so it no longer waits for
	 * a turn, and only the engine tells why the run did not start.
	 */
	@Test
	void readGivesJobMessageRefusedWhenTheEngineRefusesTheJobMessageAtTheLatestStartTime() {
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "1");
		changeEachAt(Instant.parse("2030-01-02T02:01:00Z"), JobMessageChanges::changeTheSignature);

		String run = start(aWorkflow());

		assertThat(read(run)).as("the run record").containsEntry("startBefore", "2030-01-02T02:01:00Z");
		assertFailed(read(run), "job-message-refused", "2030-01-02T02:01:00Z");
	}

	/** The start still gives the run record, and the run waits. */
	@Test
	void startGivesTheRunWhenTheJobMessageNamesARunThatCoreDoesNotHave() {
		String unknown = UUID.randomUUID().toString().replace("-", "");
		jobMessages.changeEach(jobMessage -> JobMessageChanges.nameAnotherRun(jobMessage, unknown));

		String run = start(aWorkflow());

		assertThat(read(run)).as("the run that started").containsEntry("state", "waiting");
	}

	/** Changes each job message on its way to the engine, which gets it at the time. */
	private void changeEachAt(Instant time, UnaryOperator<byte[]> change) {
		jobMessages.changeEach(jobMessage -> {
			CLOCK.set(time);
			return change.apply(jobMessage);
		});
	}

	/** The document of the run in the database, which must exist, without the tenant limit. */
	private Document storedRunOf(String run) {
		Document stored = mongo.getCollection(StoredRuns.COLLECTION).find(new Document("_id", run)).first();
		assertThat(stored).as("the stored run record %s", run).isNotNull();
		return stored;
	}

	/** The run is failed since the time, with 1 error for the full run and not for a node. */
	private static void assertFailed(Map<String, Object> run, String code, String endedAt) {
		assertThat(run).as("the run record").containsEntry("state", "failed").containsEntry("endedAt", endedAt);
		assertThat((List<?>) run.get("errors")).as("the errors").singleElement().satisfies(error -> {
			Map<?, ?> fields = (Map<?, ?>) error;
			assertThat(fields.get("code")).as("the code of the error").isEqualTo(code);
			assertThat(fields.containsKey("alias")).as("the error has an alias").isFalse();
			assertThat((String) fields.get("message")).as("the message of the error").isNotBlank();
		});
	}

	/** Makes a workflow with 1 raw request and with a workflow name of its own, and gives its key. */
	private String aWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				WorkflowFixture.withNode("request_1", """
						{ "type": "request", "method": "GET", "url": "%s/tickets" }
						""".formatted(external.url())).put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	/**
	 * Starts the workflow, which must give a run record, and gives the run ID. The engine got the job message of the run then,
	 * and it executes the run or refused it.
	 */
	private String start(String workflow) {
		String run = RunRequests
			.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
		jobMessages.awaitTheOneOf(run);
		return run;
	}

	/** The fields of the run record, which core must find. */
	private Map<String, Object> read(String run) {
		MvcTestResult read = RunRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);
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
