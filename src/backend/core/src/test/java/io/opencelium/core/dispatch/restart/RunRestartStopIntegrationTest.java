package io.opencelium.core.dispatch.restart;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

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

import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertProcessEnded;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertStoppedBeforeTheProcessEnded;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A core instance crashes during a run that must not continue to its end after the next start. The open request is a `GET`,
/// which a run that continues sends again. The application of the test class only reads and stops the runs, because 2 runs
/// of another workflow have its turns.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunRestartStopIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// In this time, an instance that wrongly continues the run sends its request.
	private static final Duration TIME_OF_A_WRONG_REQUEST = Duration.ofSeconds(2);

	private static final String TICKETS = "/tickets";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunRestartStopIntegrationTest.class, () -> dataDir);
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

	private CoreInstance instance;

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
	void startAnInstanceAndHoldTheFirstNode() {
		CLOCK.set(START);
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711, \"title\": \"Printer\" }")));
		external.holdAnswersTo(TICKETS);
		instance = new CoreInstance(CLOCK, dataDir, RunRestartStopIntegrationTest.class);
	}

	@AfterEach
	void endTheInstanceAndTheRequests() {
		instance.close();
		external.release();
	}

	/// The process of the run does not see the stop, because it has no database any more.
	@Test
	void startShowsStoppedAndSendsNothingWhenAnOpenCeliumUserStoppedTheRunBeforeTheStart() {
		String run = startUntilTheOpenRequest();
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		stop(mvc, run);
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertStoppedBeforeTheProcessEnded(stopped, "getTickets_1");
		assertEndedAtTheCrash(stopped);
		assertThat(stopped).as("the run record")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:00:00Z"));
		assertTheLaterNodesDidNotStart(stopped);
		assertNoLaterRequest(1);
		awaitNoSavedDataOf(run);
	}

	/// The start read the run record without a stop before this moment.
	@Test
	void startShowsStoppedAndSendsNothingWhenAnOpenCeliumUserStopsTheRunDirectlyBeforeTheWriteThatContinuesIt() {
		String run = startUntilTheOpenRequest();
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		CLOCK.set(START.plusSeconds(60));

		AtomicBoolean stoppedBeforeTheWrite = instance.startWithAWriteBeforeTheChangeOf("restarts",
				() -> stop(mvc, run));

		await("the stop directly before the write").atMost(LONGEST_WAIT).untilTrue(stoppedBeforeTheWrite);
		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertStoppedBeforeTheProcessEnded(stopped, "getTickets_1");
		assertThat(stopped).as("the run record")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:01:00Z"))
			.containsEntry("restarts", 0);
		assertTheLaterNodesDidNotStart(stopped);
		assertNoLaterRequest(1);
		awaitNoSavedDataOf(run);
	}

	@Test
	void stopEndsTheRunAndNoLaterNodeSendsARequestWhenTheRunContinuedAndItsRequestIsOpen() {
		String run = startUntilTheOpenRequest();
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		external.holdAnswersTo(TICKETS);
		CLOCK.set(START.plusSeconds(60));
		instance.start();
		awaitRequestsToTheTickets(2);

		stop(instance.mvc(), run);
		external.releaseAnswersTo(TICKETS);

		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertThat(stopped).as("the run record")
			.containsEntry("state", "stopped")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:01:00Z"))
			.containsEntry("restarts", 1)
			.containsEntry("errors", List.of());
		assertThat(nodesOf(stopped).get("getTickets_1")).as("the node with the open request")
			.containsEntry("state", "done");
		assertTheLaterNodesDidNotStart(stopped);
		assertNoLaterRequest(2);
		awaitNoSavedDataOf(run);
	}

	/// The copy of the files has the open run, as after a crash between the write of the end and the delete of the saved run.
	@Test
	void startChangesNothingAndDeletesTheSavedRunWhenTheRunRecordHasItsEnd() {
		String run = startUntilTheOpenRequest();
		Path files = instance.copyOfTheFiles();
		external.release();
		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc, run);
		assertThat(ended).as("the run record before the start").containsEntry("state", "completed");
		instance.end().join();
		instance.useAtTheNextStart(files);

		assertHasTheSavedRunUntilItIsReady(run);

		awaitNoSavedDataOf(run);
		assertNoLaterRequest(3);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the start").isEqualTo(ended);
	}

	/// Another core instance can show such a run as failed already, so nobody expects a request of it.
	@Test
	void startFailsTheRunWithProcessEndedAndSendsNothingWhenItsLastSignOfLifeIs7MinutesOld() {
		String run = startUntilTheOpenRequest();
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		CLOCK.set(START.plus(Duration.ofMinutes(7)));

		assertHasTheSavedRunUntilItIsReady(run);

		awaitNoSavedDataOf(run);
		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertProcessEnded(failed, "getTickets_1");
		assertEndedAtTheCrash(failed);
		assertTheLaterNodesDidNotStart(failed);
		assertNoLaterRequest(1);
	}

	/// The database can lose the newest run records, for example after a return to a backup. They can come back in this time.
	@Test
	void startSendsNothingAndKeepsTheSavedRunUntilTheLongestDowntimeWhenTheRunRecordIsMissing() {
		String run = startUntilTheOpenRequest();
		instance.crash();
		external.holdNoLaterAnswerTo(TICKETS);
		StoredRuns.remove(mongo, run);
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		assertNoLaterRequest(1);
		assertThat(DataDirectoryFiles.hold(instance.files(), run)).as("the saved run 1 minute after the crash").isTrue();
		instance.end().join();
		CLOCK.set(START.plus(Duration.ofMinutes(10)));
		instance.start();
		awaitNoSavedDataOf(run);
		assertNoLaterRequest(1);
	}

	/// The run record gets the state of the node later than the external system gets the request.
	private String startUntilTheOpenRequest() {
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		awaitRequestsToTheTickets(1);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("getTickets_1"))
				.as("the node with the open request")
				.containsEntry("state", "running"));
		return run;
	}

	private static void awaitRequestsToTheTickets(int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(external.numberOfRequestsTo(TICKETS)).as("the requests to /tickets")
				.isEqualTo(number));
	}

	private static void stop(MockMvcTester mvc, String run) {
		assertThat(RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run)).as("the stop of the run")
			.hasStatus(HttpStatus.ACCEPTED);
	}

	/// Starts the instance. Core deletes a saved run only after it read the run record, and it reads it when it is ready.
	private void assertHasTheSavedRunUntilItIsReady(String run) {
		AtomicBoolean saved = new AtomicBoolean();
		instance.start(() -> saved.set(DataDirectoryFiles.hold(instance.files(), run)));
		assertThat(saved).as("the saved run before the instance is ready").isTrue();
	}

	private void awaitNoSavedDataOf(String run) {
		await("the delete of the saved run").atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(List.of(run, "getTickets_1", "createCI_1"))
				.noneMatch(text -> DataDirectoryFiles.hold(instance.files(), text)));
	}

	/// Core wrote the run record the last time at [#START], and the next process starts later.
	private static void assertEndedAtTheCrash(Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("endedAt", "2030-01-02T02:00:00Z");
		assertThat(nodesOf(run).get("getTickets_1")).as("the node with the open request")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z");
	}

	private static void assertTheLaterNodesDidNotStart(Map<String, Object> run) {
		assertThat(nodesOf(run)).as("the nodes")
			.containsEntry("createCI_1", Map.of("state", "not-started"))
			.containsEntry("notify_1", Map.of("state", "not-started"));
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
