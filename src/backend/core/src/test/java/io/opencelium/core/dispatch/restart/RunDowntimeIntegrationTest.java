package io.opencelium.core.dispatch.restart;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.dispatch.queue.TenantsWithRuns;
import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertDowntimeTooLong;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A core instance crashes during a run and starts again some hours or days later. The open request of a run that must
/// continue is a `GET`, which the next process sends again. The application of the test class only reads the runs, because 2
/// runs of another workflow have its turns.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunDowntimeIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// In this time, an instance that wrongly continues the run sends its request.
	private static final Duration TIME_OF_A_WRONG_REQUEST = Duration.ofSeconds(2);

	private static final String LONGEST_DOWNTIME = "runs.max-downtime-hours";

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunDowntimeIntegrationTest.class, () -> dataDir);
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

	private CoreInstance instance;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void startAnInstanceThatGetsEachRun() {
		CLOCK.set(START);
		StoredRuns.removeEach(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711, \"title\": \"Printer\" }")));
		RunRequests.holdTheTurns(mvc, jobMessages);
		instance = new CoreInstance(CLOCK, dataDir, RunDowntimeIntegrationTest.class);
	}

	@AfterEach
	void endTheInstanceTheRequestsAndTheHold() {
		instance.close();
		external.release();
		jobMessages.letGo();
	}

	@Test
	void startFailsTheRunWithDowntimeTooLongAndSendsNothingWhenItsDowntimeIsLongerThan24Hours() {
		external.holdAnswersTo(OBJECTS);
		String run = startUntilTheOpenRequestOf("createCI_1", WorkflowFixture.withASequence());
		instance.crash();
		external.holdNoLaterAnswerTo(OBJECTS);
		CLOCK.set(START.plus(Duration.ofHours(24)).plusSeconds(1));

		assertHasTheSavedRunUntilItIsReady(run);

		awaitNoSavedDataOf(run);
		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertDowntimeTooLong(failed, "createCI_1");
		assertThat(failed).as("the run record")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("restarts", 0);
		assertThat(nodesOf(failed).get("getTickets_1")).as("the finished node")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("notify_1", Map.of("state", "not-started"));
		assertNoLaterRequest(2);
	}

	/// The run record shows the first node as open, because the process lost the database before its crash. Only the files of
	/// the process show that the node ended.
	@Test
	void startShowsTheNodeThatEndedWithoutTheDatabaseAsDoneWhenTheLongestDowntimeIsOver() {
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(OBJECTS);
		String run = startUntilTheOpenRequestOf("getTickets_1", WorkflowFixture.withASequence());
		instance.relay().cut();
		external.releaseAnswersTo(TICKETS);
		awaitRequestsTo(OBJECTS, 1);
		instance.crash();
		external.holdNoLaterAnswerTo(OBJECTS);
		CLOCK.set(START.plus(Duration.ofHours(24)).plusSeconds(1));

		instance.start();

		await("the stored end").atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.find(mongo, run)).containsEntry("state", "failed"));
		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertDowntimeTooLong(failed, "createCI_1");
		assertThat(nodesOf(failed).get("getTickets_1")).as("the finished node")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertNoLaterRequest(2);
	}

	/// The engine does not open the damaged job message, so only the run record gives the end.
	@Test
	void startFailsTheRunWithDowntimeTooLongWhenTheEngineCannotReadItsSavedData() throws SQLException {
		external.holdAnswersTo(OBJECTS);
		String run = startUntilTheOpenRequestOf("createCI_1", WorkflowFixture.withASequence());
		instance.crash();
		external.holdNoLaterAnswerTo(OBJECTS);
		damageTheSavedJobMessageOf(run);
		CLOCK.set(START.plus(Duration.ofHours(24)).plusSeconds(1));

		instance.start();

		awaitNoSavedDataOf(run);
		assertDowntimeTooLong(RunRequests.readAsTheDefaultAdmin(mvc, run), "createCI_1");
		assertThat(StoredRuns.find(mongo, run)).as("the stored run record").containsEntry("state", "failed");
		assertNoLaterRequest(2);
	}

	/// With `wait`, the next run of the workflow starts only when core wrote the end of the run.
	@Test
	void theNextRunStartsAfterTheLongestDowntimeWhenAnOperatorRepairedTheRunRecordAfterTheStart(CapturedOutput output) {
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.putObject("settings").put("secondStart", "wait");
		external.holdAnswersTo(OBJECTS);
		String run = startUntilTheOpenRequestOf("createCI_1", workflow);
		instance.crash();
		external.holdNoLaterAnswerTo(OBJECTS);
		Document stored = StoredRuns.find(mongo, run);
		StoredRuns.damageTheTimes(mongo, run);
		CLOCK.set(START.plus(Duration.ofHours(1)));
		instance.start();
		await("the log line about the damaged run record").atMost(LONGEST_WAIT)
			.until(() -> output.getOut()
				.contains("The run record of the run " + run + " is damaged, so core does not continue the run."));
		mongo.getCollection(StoredRuns.COLLECTION).replaceOne(new Document("_id", run), stored);

		CLOCK.set(START.plus(Duration.ofHours(24)).plusSeconds(1));
		String next = RunRequests.runOf(RunRequests.start(instance.mvc(),
				LoginRequests.sessionJwtOfTheDefaultAdmin(instance.mvc()), stored.getString("workflowKey")));

		assertThat(RunRequests.awaitTheEnd(mvc, next)).as("the next run").containsEntry("state", "completed");
		assertDowntimeTooLong(RunRequests.readAsTheDefaultAdmin(mvc, run), "createCI_1");
	}

	@Test
	void startContinuesTheRunWhenItsDowntimeIsShorterThan24Hours() {
		external.holdAnswersTo(TICKETS);
		String run = startUntilTheOpenRequestOf("getTickets_1", WorkflowFixture.withASequence());
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		CLOCK.set(START.plus(Duration.ofHours(24)).minusSeconds(60));

		instance.start();

		assertCompletes(run, 1);
	}

	@Test
	void startContinuesTheRunWhenOnlyTheSumOfItsDowntimesIsLongerThan24Hours() {
		external.holdAnswersTo(TICKETS);
		String run = startUntilTheOpenRequestOf("getTickets_1", WorkflowFixture.withASequence());
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		external.holdAnswersTo(TICKETS);
		Instant secondStart = START.plus(Duration.ofHours(20));
		CLOCK.set(secondStart);
		instance.start();
		awaitRequestsTo(TICKETS, 2);
		await("the sign of life of the second process").atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.signOfLifeOf(mongo, run)).isEqualTo(secondStart));
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		CLOCK.set(START.plus(Duration.ofHours(40)));

		instance.start();

		assertCompletes(run, 2);
	}

	/// The longest downtime is 1 hour at the turn of the run and 24 hours at the crash.
	@Test
	void startFailsTheRunAfterTheLongestDowntimeOfItsTurnWhenAnAdminChangedTheSettingAfterTheTurn() {
		SettingsRequests.set(mvc, LONGEST_DOWNTIME, "1");
		external.holdAnswersTo(OBJECTS);
		String run = startUntilTheOpenRequestOf("createCI_1", WorkflowFixture.withASequence());
		SettingsRequests.set(mvc, LONGEST_DOWNTIME, "null");
		instance.crash();
		external.holdNoLaterAnswerTo(OBJECTS);
		CLOCK.set(START.plus(Duration.ofMinutes(61)));

		instance.start();

		awaitNoSavedDataOf(run);
		assertDowntimeTooLong(RunRequests.readAsTheDefaultAdmin(mvc, run), "createCI_1");
		assertNoLaterRequest(2);
	}

	@Test
	void startContinuesTheRunAfter30DaysWhenTheSettingHasItsHighestValue() {
		SettingsRequests.set(mvc, LONGEST_DOWNTIME, "2147483647");
		external.holdAnswersTo(TICKETS);
		String run = startUntilTheOpenRequestOf("getTickets_1", WorkflowFixture.withASequence());
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		CLOCK.set(START.plus(Duration.ofDays(30)));

		instance.start();

		assertCompletes(run, 1);
	}

	@Test
	void startContinuesTheRunToItsEndWhenOnlyItsDowntimeIsLongerThanTheLongestRunTime() {
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.putObject("settings").put("maxDurationSeconds", 3600);
		external.holdAnswersTo(TICKETS);
		String run = startUntilTheOpenRequestOf("getTickets_1", workflow);
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		external.holdAnswersTo(TICKETS);
		CLOCK.set(START.plus(Duration.ofHours(10)));
		instance.start();
		awaitRequestsTo(TICKETS, 2);

		CLOCK.advance(Duration.ofMinutes(30));
		external.releaseAnswersTo(TICKETS);

		assertCompletes(run, 1);
	}

	/// The database connection is closed then, and the next process ends these runs.
	@Test
	void endWritesNoErrorAboutTheOpenRunsWhenCoreStillLooksForThem(CapturedOutput output) throws InterruptedException {
		assertThat(instance.end()).as("the end of the first process").succeedsWithin(CoreInstance.LONGEST_END);
		CompletableFuture<Thread> search = new CompletableFuture<>();
		CountDownLatch coreEnded = new CountDownLatch(1);
		instance.start(() -> {
		}, holdTheSearchForTheOpenRuns(search, coreEnded));
		assertThat(search).as("the search").succeedsWithin(LONGEST_WAIT);

		assertThat(instance.end()).as("the end of core").succeedsWithin(CoreInstance.LONGEST_END);
		coreEnded.countDown();

		assertThat(search.join().join(LONGEST_WAIT)).as("the end of the search").isTrue();
		assertThat(output).doesNotContain("Core could not end the open runs");
	}

	/// The run record gets the state of the node later than the external system gets the request.
	private String startUntilTheOpenRequestOf(String node, ObjectNode workflow) {
		String run = RunRequests.makeAndStart(instance.mvc(), workflow, external);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get(node))
				.as("the node with the open request")
				.containsEntry("state", "running"));
		awaitRequestsTo(node.equals("getTickets_1") ? TICKETS : OBJECTS, 1);
		return run;
	}

	private static BeanPostProcessor holdTheSearchForTheOpenRuns(CompletableFuture<Thread> search,
			CountDownLatch letGo) {
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String name) {
				if (bean instanceof TenantsWithRuns tenants) {
					TenantsWithRuns spy = Mockito.spy(tenants);
					Mockito.doAnswer(call -> {
						search.complete(Thread.currentThread());
						letGo.await();
						return call.callRealMethod();
					}).when(spy).find();
					return spy;
				}
				return bean;
			}
		};
	}

	private void damageTheSavedJobMessageOf(String run) throws SQLException {
		Path workingFile = DataDirectoryFiles.below(instance.files())
			.stream()
			.filter(file -> file.endsWith("runs.db"))
			.findFirst()
			.orElseThrow();
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + workingFile);
				Statement overwrite = connection.createStatement();
				PreparedStatement change = connection
					.prepareStatement("UPDATE run SET job_message = zeroblob(16) WHERE id = ?")) {
			// Else this change leaves a copy of the run ID in the file, and the delete of core cannot remove it.
			overwrite.execute("PRAGMA secure_delete = ON");
			change.setString(1, run);
			assertThat(change.executeUpdate()).as("the damaged job messages").isEqualTo(1);
		}
	}

	private static void awaitRequestsTo(String path, int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(
					() -> assertThat(external.numberOfRequestsTo(path)).as("the requests to %s", path).isEqualTo(number));
	}

	private void assertCompletes(String run, int restarts) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of())
			.containsEntry("restarts", restarts);
	}

	/// Starts the instance. Core deletes a saved run only after it read the run record, and it reads it when it is ready.
	private void assertHasTheSavedRunUntilItIsReady(String run) {
		AtomicBoolean saved = new AtomicBoolean();
		instance.start(() -> saved.set(DataDirectoryFiles.hold(instance.files(), run)));
		assertThat(saved).as("the saved run before the instance is ready").isTrue();
	}

	private void awaitNoSavedDataOf(String run) {
		await("the delete of the saved run").atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(DataDirectoryFiles.hold(instance.files(), run)).isFalse());
	}

	private static void assertNoLaterRequest(int requestsBeforeTheStart) {
		await().during(TIME_OF_A_WRONG_REQUEST)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(external.server().getAllServeEvents())
				.as("the requests to the external system")
				.hasSize(requestsBeforeTheStart));
	}

	/// Puts the record of the job messages between core and the transport of the application of the test class.
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
