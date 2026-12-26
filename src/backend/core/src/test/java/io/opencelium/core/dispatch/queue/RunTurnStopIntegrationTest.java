package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * An OpenCelium user stops a run that waits for its turn. No engine has such a run, so core itself writes its end.
 * <ul>
 * <li>The response of the stop has the status code 202, and it already shows the state {@code stopped} with the time of the
 * stop as the end of the run. The run record keeps the workflow name of the start, and it has no revision number.</li>
 * <li>The run gets no turn after the stop: the engine gets no job message of it, and the run record does not change. Another
 * waiting run of the same workflow starts as usual.</li>
 * <li>A second stop gives the status code 409 and {@code run-ended}. A stop at the latest start time of the run gives the
 * same response, because the run is failed then. A sender without {@code execute} on the workflow does not see this.</li>
 * </ul>
 * 2 other runs have the turns of core until the test lets them go. The workflow sends no request. The owner starts the run
 * at 02:00:00, and the clock of the application moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunTurnStopIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final String STOP = "2030-01-02T02:00:03Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/** In this time, core would give the stopped run a turn. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunTurnStopIntegrationTest.class, () -> dataDir);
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

	@BeforeEach
	void resetTheClockAndTheDataAndHoldTheTurns() {
		CLOCK.set(Instant.parse(START));
		StoredRuns.removeEach(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		RunRequests.holdTheTurns(mvc, jobMessages);
	}

	@AfterEach
	void letTheTurnsGo() {
		jobMessages.letGo();
	}

	/** The later run has the same workflow. It shows that core gave the turns after the stop. */
	@Test
	void stopGivesTheStoppedRunAtOnceAndOnlyTheLaterRunStartsWhenTheRunWaitsForItsTurn() {
		String workflow = makeAWorkflow();
		String run = start(workflow);
		String later = start(workflow);

		CLOCK.set(Instant.parse(STOP));
		MvcTestResult stop = RunRequests.stop(mvc, owner.sessionJwt(), run);

		assertThat(stop).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		Map<String, Object> stopped = WorkflowRequests.fieldsOf(stop);
		assertThat(stopped).as("the run record of the stop")
			.containsEntry("run", run)
			.containsEntry("state", "stopped")
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", STOP)
			.containsEntry("stop", Map.of("username", LoginRequests.usernameOf(mongo, owner), "requestedAt", STOP))
			.containsEntry("workflow", workflowWithoutARevision(workflow))
			.containsEntry("errors", List.of());
		jobMessages.letGo();
		assertThat(RunRequests.awaitTheEnd(mvc, later)).as("the later run").containsEntry("state", "completed")
			.containsEntry("stop", null);
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.numberOf(run)).as("the job messages of the stopped run").isZero());
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the free turns")
			.isEqualTo(stopped);
	}

	/** Only the checks at the turn need the user ID, so a run that got its turn or a stop does not keep it. */
	@Test
	void startKeepsTheUserIdOfTheSenderOnlyUntilTheStopOrTheTurnWhenTheRunWaits() {
		String workflow = makeAWorkflow();
		String stopped = start(workflow);
		String completed = start(workflow);
		assertThat(StoredRuns.find(mongo, stopped)).as("the run that waits").containsEntry("senderId", owner.userId());

		assertThat(RunRequests.stop(mvc, owner.sessionJwt(), stopped)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
		jobMessages.letGo();

		assertThat(RunRequests.awaitTheEnd(mvc, completed)).as("the later run").containsEntry("state", "completed");
		assertThat(StoredRuns.find(mongo, stopped)).as("the run after its stop").doesNotContainKey("senderId");
		assertThat(StoredRuns.find(mongo, completed)).as("the run after its turn").doesNotContainKey("senderId");
	}

	/** The default admin sends the second stop 2 seconds after the first one. */
	@Test
	void stopGivesRunEndedAndKeepsTheFirstStopWhenTheRunWasStoppedDuringItsWait() {
		String run = start(makeAWorkflow());
		CLOCK.set(Instant.parse(STOP));
		MvcTestResult first = RunRequests.stop(mvc, owner.sessionJwt(), run);
		assertThat(first).as("the first stop").hasStatus(HttpStatus.ACCEPTED);

		CLOCK.set(Instant.parse("2030-01-02T02:00:05Z"));
		MvcTestResult second = RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);

		LoginRequests.assertProblem(second, HttpStatus.CONFLICT, "run-ended");
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the second stop")
			.isEqualTo(WorkflowRequests.fieldsOf(first));
	}

	/** The longest wait is 1 minute here. No write changed the run record when the run failed at 02:01:00. */
	@ParameterizedTest(name = "the access level {0}")
	@CsvSource({ "execute, 409, run-ended", "view, 403, access-denied", "none, 404, run-not-found" })
	void stopGivesRunEndedOnlyToASenderWithExecuteWhenTheLatestStartTimeOfTheRunIsThere(String level, int statusCode,
			String code) {
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "1");
		LoggedInUser sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String workflow = makeAWorkflow();
		if (!level.equals("none")) {
			assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
					InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, sender), level)))
				.as("the share of the workflow").hasStatusOk();
		}
		String run = start(workflow);
		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));

		MvcTestResult stop = RunRequests.stop(mvc, sender.sessionJwt(), run);

		LoginRequests.assertProblem(stop, HttpStatus.valueOf(statusCode), code);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the refused stop")
			.containsEntry("state", "failed")
			.containsEntry("endedAt", "2030-01-02T02:01:00Z")
			.containsEntry("stop", null);
	}

	private static Map<String, Object> workflowWithoutARevision(String key) {
		Map<String, Object> workflow = new HashMap<>(Map.of("key", key, "name", "Sync tickets"));
		workflow.put("revision", null);
		return workflow;
	}

	/** Makes a workflow of the owner that sends no request, and gives its key. */
	private String makeAWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withoutARequest().put("name", "Sync tickets").toString()));
	}

	/** The owner starts the workflow. Gives the run ID. */
	private String start(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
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
