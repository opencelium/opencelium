package io.opencelium.core.dispatch.restart;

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
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertDowntimeTooLong;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertStoppedBeforeTheProcessEnded;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A core instance crashes during a run and does not come back, while the application of the test class is another core
/// instance of the same installation. Only 1 run of the workflow can be open at a time, so its next run shows that the
/// other instance ended the lost one. The crash is at [#START], directly after the last sign of life.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunDowntimeInstancesTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// In this time, an instance gives a turn or sends a request that must not come.
	private static final Duration TIME_OF_A_WRONG_REQUEST = Duration.ofSeconds(2);

	private static final int REQUESTS_OF_THE_LOST_RUN = 2;

	private static final int REQUESTS_OF_A_COMPLETED_RUN = 3;

	private static final String OBJECTS = "/objects";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunDowntimeInstancesTest.class, () -> dataDir);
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
	void startTheInstanceThatCrashes() {
		CLOCK.set(START);
		StoredRuns.removeEach(mongo);
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711, \"title\": \"Printer\" }")));
		instance = new CoreInstance(CLOCK, dataDir, RunDowntimeInstancesTest.class);
	}

	@AfterEach
	void endTheInstanceTheRequestsAndTheHold() {
		instance.close();
		external.release();
		jobMessages.letGo();
	}

	/// The next run starts 30 minutes before the end of the downtime, because its latest start time comes 1 hour later.
	@Test
	void theOtherInstanceFailsTheRunWithDowntimeTooLongAndStartsTheNextRunWhenTheLongestDowntimeIsOver() {
		String workflow = aWorkflowWithWait();
		String run = startInTheInstanceUntilTheOpenRequest(workflow);
		crashTheInstance();
		CLOCK.set(START.plus(Duration.ofHours(24)).minus(Duration.ofMinutes(30)));
		String next = start(mvc, workflow);

		CLOCK.set(START.plus(Duration.ofHours(24)).minusSeconds(1));
		assertStaysOpenWhileTheNextRunWaits(run, next);
		CLOCK.set(START.plus(Duration.ofHours(24)).plusSeconds(1));

		assertCompletes(next);
		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertDowntimeTooLong(failed, "createCI_1");
		assertEndedAtTheCrash(failed);
		assertThat(StoredRuns.find(mongo, run)).as("the stored run record").containsEntry("state", "failed");
		assertTheLaterStartOfTheCrashedInstanceChangesNothing(run, failed);
	}

	@Test
	void theOtherInstanceShowsStoppedAndStartsTheNextRunWhenTheStoppedRunHasADowntimeOfMoreThan5Minutes() {
		String workflow = aWorkflowWithWait();
		String run = startInTheInstanceUntilTheOpenRequest(workflow);
		stop(instance.mvc(), run);
		crashTheInstance();
		String next = start(mvc, workflow);

		CLOCK.set(START.plus(Duration.ofMinutes(5)).minusSeconds(1));
		assertStaysOpenWhileTheNextRunWaits(run, next);
		CLOCK.set(START.plus(Duration.ofMinutes(5)).plusSeconds(1));

		assertCompletes(next);
		Map<String, Object> stopped = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertStoppedBeforeTheProcessEnded(stopped, "createCI_1");
		assertEndedAtTheCrash(stopped);
		assertThat(stopped).as("the run record")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:00:00Z"));
		assertThat(StoredRuns.find(mongo, run)).as("the stored run record").containsEntry("state", "stopped");
		assertTheLaterStartOfTheCrashedInstanceChangesNothing(run, stopped);
	}

	@Test
	void stopThroughTheOtherInstanceGivesAStoppedRunWhenItsDowntimeIsAlreadyLongerThan5Minutes() {
		String run = startInTheInstanceUntilTheOpenRequest(aWorkflowWithWait());
		crashTheInstance();
		CLOCK.set(START.plus(Duration.ofMinutes(10)));

		stop(mvc, run);

		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertStoppedBeforeTheProcessEnded(stopped, "createCI_1");
		assertThat(stopped).as("the run record")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:10:00Z"));
	}

	/// The run record gets the state of the node later than the external system gets the request.
	private String startInTheInstanceUntilTheOpenRequest(String workflow) {
		RunRequests.holdTheTurns(mvc, jobMessages);
		external.holdAnswersTo(OBJECTS);
		String run = start(instance.mvc(), workflow);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("createCI_1"))
				.as("the node with the open request")
				.containsEntry("state", "running"));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(external.numberOfRequestsTo(OBJECTS)).as("the open requests").isEqualTo(1));
		return run;
	}

	/// The other instance can give turns from now on.
	private void crashTheInstance() {
		instance.crash();
		external.holdNoLaterAnswerTo(OBJECTS);
		jobMessages.letGo();
	}

	private void assertStaysOpenWhileTheNextRunWaits(String run, String next) {
		await().during(TIME_OF_A_WRONG_REQUEST).atMost(LONGEST_WAIT).untilAsserted(() -> {
			assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run of the crashed instance")
				.containsEntry("state", "running");
			assertThat(RunRequests.readAsTheDefaultAdmin(mvc, next)).as("the next run").containsEntry("state", "waiting");
		});
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the next run").containsEntry("state", "completed");
	}

	private static void assertEndedAtTheCrash(Map<String, Object> run) {
		assertThat(run).as("the run record")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("restarts", 0);
		assertThat(nodesOf(run).get("getTickets_1")).as("the finished node").containsEntry("state", "done");
		assertThat(nodesOf(run)).as("the nodes").containsEntry("notify_1", Map.of("state", "not-started"));
	}

	private void assertTheLaterStartOfTheCrashedInstanceChangesNothing(String run, Map<String, Object> ended) {
		assertThat(DataDirectoryFiles.hold(instance.files(), run)).as("the saved run before the start").isTrue();
		CLOCK.advance(Duration.ofMinutes(10));

		instance.start();

		await("the delete of the saved run").atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(DataDirectoryFiles.hold(instance.files(), run)).isFalse());
		await().during(TIME_OF_A_WRONG_REQUEST)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(external.server().getAllServeEvents()).as("the requests of the 2 runs")
				.hasSize(REQUESTS_OF_THE_LOST_RUN + REQUESTS_OF_A_COMPLETED_RUN));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the start").isEqualTo(ended);
	}

	private static void stop(MockMvcTester mvc, String run) {
		assertThat(RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run)).as("the stop of the run")
			.hasStatus(HttpStatus.ACCEPTED);
	}

	private String aWorkflowWithWait() {
		ObjectNode workflow = WorkflowFixture.withASequence().put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", "wait");
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.toString().replace("https://api.example.com", external.url())));
	}

	private static String start(MockMvcTester mvc, String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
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
