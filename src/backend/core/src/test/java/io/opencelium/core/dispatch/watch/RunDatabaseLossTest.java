package io.opencelium.core.dispatch.watch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.MongoRelay;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertProcessEnded;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The database of core does not answer while a run is open.
 * <ul>
 * <li>The run continues for 4 minutes. Then it sends no new request, and it is failed with {@code database-lost}. The run
 * record shows this when the database answers again.</li>
 * <li>When a run ends during the loss, core writes its end later. But after the time of a lost process, the run record
 * already shows {@code process-ended}, and the later write does not change it, also after a successful last node.</li>
 * <li>The same applies to a run that is still open when the database comes back. It does not change into a running one, and
 * it sends no new request.</li>
 * <li>Core confirms the end of a run to the engine only when the run record has it. The engine deletes the data of the run
 * then.</li>
 * </ul>
 * A relay stands between the application and MongoDB. It takes the database away and gives it back. The workflow has the 3
 * {@code request} nodes {@code getTickets_1}, {@code createCI_1} and {@code notify_1} in sequence. The clock of the
 * application moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunDatabaseLossTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/** The external system is in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/** In real time. The driver of MongoDB finds the database again in this time, and core then writes the states. */
	private static final Duration LONGEST_RETURN_OF_THE_DATABASE = Duration.ofSeconds(20);

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static final MongoRelay RELAY = new MongoRelay();

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add(OpenCeliumProperties.DATA_DIR, () -> dataDir.toString());
		registry.add(BootstrapProperties.MONGODB_URI, () -> LocalMongo.uriThrough(RELAY.port(), RunDatabaseLossTest.class));
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	OpenRunRecords records;

	@Autowired
	RecordedJobMessages jobMessages;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheFakes() {
		CLOCK.set(START);
		jobMessages.reset();
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711, "title": "Printer" }""")));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "id": 9001 }""").withStatus(201)));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
	}

	@AfterEach
	void endTheRequestsAndTheLoss() {
		external.release();
		RELAY.restore();
	}

	/**
	 * The connections stay open and give no answer, so a call of the database does not end. The run starts at 03:00:00, 1
	 * hour after the end of the last run. This hour is no loss of the database.
	 */
	@Test
	void readGivesDatabaseLostAndTheRunSendsNoNewRequestWhenTheDatabaseGivesNoAnswerFor4Minutes() {
		String workflow = aWorkflow();
		RunRequests.awaitTheEnd(mvc, start(workflow));
		external.server().resetRequests();
		CLOCK.set(Instant.parse("2030-01-02T03:00:00Z"));
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(OBJECTS);
		String run = start(workflow);
		awaitTheRequestTo(TICKETS);
		awaitTheOpenNode(run, "getTickets_1");

		RELAY.freeze();
		// Each answer from before the loss comes in this time, so none of them counts as an answer at 03:03:59.
		assertNoRequestDuring(Duration.ofSeconds(1), OBJECTS);
		CLOCK.set(Instant.parse("2030-01-02T03:03:59Z"));
		external.releaseAnswersTo(TICKETS);
		awaitTheRequestTo(OBJECTS);
		CLOCK.set(Instant.parse("2030-01-02T03:04:01Z"));
		assertNoRequestDuring(Duration.ofSeconds(3), MESSAGES);
		external.releaseAnswersTo(OBJECTS);
		assertNoRequestDuring(Duration.ofSeconds(1), MESSAGES);
		RELAY.restore();

		await().atMost(LONGEST_RETURN_OF_THE_DATABASE)
			.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record")
				.containsEntry("state", "failed"));
		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertThat(singleErrorOf(failed)).containsEntry("code", "database-lost").doesNotContainKeys("alias", "path");
		assertThat(nodesOf(failed).get("getTickets_1")).as("the node before the loss").containsEntry("state", "done");
		assertThat(nodesOf(failed).get("createCI_1")).as("the open node")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 201);
		assertThat(nodesOf(failed).get("notify_1")).as("the later node").isEqualTo(Map.of("state", "not-started"));
	}

	/**
	 * The last node gets its successful response during the loss, and the database comes back 6 minutes later. A call of the
	 * database fails after 2 seconds of real time. So each write from before the move of the clock is over when the database
	 * comes back, and core still has the end of the run to write.
	 */
	@Test
	void readKeepsProcessEndedWhenTheDatabaseComesBack6MinutesAfterTheLastNodeWasDoneWithoutIt() {
		String run = startUntilTheLastRequest();
		endTheRunWithoutTheDatabase(Instant.parse("2030-01-02T02:06:01Z"));
		RELAY.restore();

		await().atMost(LONGEST_RETURN_OF_THE_DATABASE)
			.untilAsserted(() -> assertThat(records.tenants()).as("the tenants with a write that is open").isEmpty());
		assertProcessEnded(RunRequests.readAsTheDefaultAdmin(mvc, run), "notify_1");
	}

	/**
	 * The request of the second node is open during the full loss and also after it. So the process has an open run and an
	 * answer of the database, and its next write comes after the calculated end of the run.
	 */
	@Test
	void readKeepsProcessEndedAndTheRunSendsNoNewRequestWhenTheRunIsStillOpenAtTheReturnOfTheDatabaseAfter6Minutes() {
		external.holdAnswersTo(OBJECTS);
		String run = start(aWorkflow());
		awaitTheRequestTo(OBJECTS);
		awaitTheOpenNode(run, "createCI_1");

		RELAY.cut();
		CLOCK.set(Instant.parse("2030-01-02T02:06:01Z"));
		// A call of the database fails after 2 seconds, so each write from before the move of the clock is over.
		assertNoRequestDuring(Duration.ofSeconds(4), MESSAGES);
		RELAY.restore();

		assertStaysProcessEnded(run, "createCI_1");
		external.release();
		assertStaysProcessEnded(run, "createCI_1");
		assertNoRequestDuring(Duration.ofSeconds(1), MESSAGES);
		assertThat(records.tenants()).as("the tenants with a write that is open").isEmpty();
	}

	@Test
	void coreConfirmsTheEndOnlyAfterTheRunRecordHasItWhenTheFirstWritesOfTheEndFail() {
		String run = startUntilTheLastRequest();
		Map<String, List<Object>> statesAtTheConfirmation = recordTheStateAtEachConfirmation();

		endTheRunWithoutTheDatabase(START);
		assertThat(jobMessages.confirmations()).as("the confirmations without a stored end").doesNotContain(run);
		RELAY.restore();

		await().atMost(LONGEST_RETURN_OF_THE_DATABASE)
			.untilAsserted(() -> assertThat(statesAtTheConfirmation.getOrDefault(run, List.of()))
				.as("the state in the run record at the confirmation")
				.containsOnly("completed"));
	}

	/** The engine has the data of this run too, and no later write changes the run record. */
	@Test
	void coreConfirmsTheEndWhenTheRunRecordAlreadyHasAnEndAtTheLateWrite() {
		String run = startUntilTheLastRequest();
		Map<String, List<Object>> statesAtTheConfirmation = recordTheStateAtEachConfirmation();
		endTheRunWithoutTheDatabase(Instant.parse("2030-01-02T02:06:01Z"));
		RELAY.restore();

		await().atMost(LONGEST_RETURN_OF_THE_DATABASE)
			.untilAsserted(() -> assertThat(statesAtTheConfirmation.getOrDefault(run, List.of()))
				.as("the state in the run record at the confirmation")
				.containsOnly("failed"));
		assertProcessEnded(RunRequests.readAsTheDefaultAdmin(mvc, run), "notify_1");
	}

	private String startUntilTheLastRequest() {
		external.holdAnswersTo(MESSAGES);
		String run = start(aWorkflow());
		awaitTheRequestTo(MESSAGES);
		awaitTheOpenNode(run, "notify_1");
		return run;
	}

	/** A call of the database fails after 2 seconds of real time, so at least 1 write of the end fails in these 4 seconds. */
	private void endTheRunWithoutTheDatabase(Instant time) {
		RELAY.cut();
		external.releaseAnswersTo(MESSAGES);
		CLOCK.set(time);
		await().during(Duration.ofSeconds(4))
			.atMost(LONGEST_RETURN_OF_THE_DATABASE)
			.untilAsserted(() -> assertThat(records.tenants()).as("the tenants with a write that is open").hasSize(1));
	}

	private Map<String, List<Object>> recordTheStateAtEachConfirmation() {
		return jobMessages.readAtEachConfirmation(
				confirmed -> RunRequests.readAsTheDefaultAdmin(mvc, confirmed).get("state"));
	}

	/** The watch of the application writes some times in these 3 seconds of real time. */
	private void assertStaysProcessEnded(String run, String openNode) {
		await().during(Duration.ofSeconds(3))
			.atMost(LONGEST_RETURN_OF_THE_DATABASE)
			.untilAsserted(() -> assertProcessEnded(RunRequests.readAsTheDefaultAdmin(mvc, run), openNode));
	}

	private static void awaitTheRequestTo(String path) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(1, anyRequestedFor(urlPathEqualTo(path))));
	}

	/** So the database has each earlier state of the run before the test takes it away. */
	private void awaitTheOpenNode(String run, String alias) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(
					() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get(alias)).as("the open node")
						.containsEntry("state", "running"));
	}

	private static void assertNoRequestDuring(Duration time, String path) {
		await().during(time)
			.atMost(time.plus(LONGEST_WAIT))
			.untilAsserted(() -> assertThat(external.server().findAll(anyRequestedFor(urlPathEqualTo(path))))
				.as("the requests to %s", path)
				.isEmpty());
	}

	/** Makes the workflow for the default admin, with a workflow name of its own, and gives its key. */
	private String aWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				WorkflowFixture.withASequence()
					.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	private String start(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
