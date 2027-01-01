package io.opencelium.core.dispatch.restart;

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

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertDowntimeTooLong;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertProcessEnded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A core instance crashes while it gives the engine the job message of a run, so its files have no data of this run. The
/// next process of these files must find the run in the database and end it at once. The application of the test class only
/// reads the runs, because 2 runs of another workflow have its turns.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunProcessEndedIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// In this time, an instance that wrongly has the run ends it.
	private static final Duration TIME_OF_A_WRONG_END = Duration.ofSeconds(2);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunProcessEndedIntegrationTest.class, () -> dataDir);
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
	RecordedJobMessages ofTheApplication;

	private final RecordedJobMessages ofTheCrashedProcess = new RecordedJobMessages();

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
	void startAnInstanceThatHoldsItsJobMessages() {
		CLOCK.set(START);
		StoredRuns.removeEach(mongo);
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711, \"title\": \"Printer\" }")));
		RunRequests.holdTheTurns(mvc, ofTheApplication);
		instance = new CoreInstance(CLOCK, dataDir, RunProcessEndedIntegrationTest.class, ofTheCrashedProcess);
		ofTheCrashedProcess.hold();
	}

	/// The engine of the crashed process lives on in this JVM. It refuses the empty job message, so it starts no run.
	@AfterEach
	void endTheInstanceAndTheHolds() {
		ofTheCrashedProcess.changeEach(_ -> new byte[0]);
		ofTheCrashedProcess.letGo();
		instance.close();
		ofTheApplication.letGo();
	}

	@Test
	void startFailsTheRunWithProcessEndedAndTheNextRunStartsWhenTheEngineDidNotAcceptItBeforeTheCrash() {
		String workflow = aWorkflowWithWait();
		String run = startUntilTheHeldJobMessage(workflow);
		instance.crash();
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		assertProcessEnded(failed);
		assertThat(failed).as("the run record")
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("restarts", 0);
		assertThat(external.server().getAllServeEvents()).as("the requests of the run").isEmpty();
		assertThat(RunRequests.awaitTheEnd(mvc, start(workflow))).as("the next run of the workflow")
			.containsEntry("state", "completed");
	}

	@Test
	void startKeepsTheDowntimeTooLongOfTheEarlierReadWhenItsOwnProcessStartsAfterTheLongestDowntime() {
		String run = startUntilTheHeldJobMessage(aWorkflowWithWait());
		instance.crash();
		CLOCK.set(START.plus(Duration.ofHours(24)).plusSeconds(1));
		Map<String, Object> beforeTheStart = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertDowntimeTooLong(beforeTheStart);

		instance.start();

		await("the stored end").atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.find(mongo, run)).containsEntry("state", "failed"));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the start")
			.isEqualTo(beforeTheStart);
		assertThat(external.server().getAllServeEvents()).as("the requests of the run").isEmpty();
	}

	@Test
	void startOfAnotherInstanceKeepsTheRunOpenUntilTheStartOfItsOwnProcessWhenTheEngineDidNotAcceptIt() {
		String run = startUntilTheHeldJobMessage(aWorkflowWithWait());
		instance.crash();

		try (CoreInstance _ = new CoreInstance(CLOCK, dataDir, RunProcessEndedIntegrationTest.class)) {
			await().during(TIME_OF_A_WRONG_END)
				.atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run))
					.as("the run after the start of another instance")
					.containsEntry("state", "waiting"));
		}
		instance.start();

		assertProcessEnded(RunRequests.awaitTheEnd(mvc, run));
	}

	@Test
	void startShowsStoppedWhenAnOpenCeliumUserStoppedTheRunBeforeTheCrashAndTheEngineDidNotAcceptIt() {
		String run = startUntilTheHeldJobMessage(aWorkflowWithWait());
		assertThat(RunRequests.stop(instance.mvc(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run)).as("the stop")
			.hasStatus(HttpStatus.ACCEPTED);
		instance.crash();
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("state", "stopped")
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:00:00Z"))
			.containsEntry("errors", List.of());
		assertThat(external.server().getAllServeEvents()).as("the requests of the run").isEmpty();
	}

	/// The run has its turn then, and the engine does not know it.
	private String startUntilTheHeldJobMessage(String workflow) {
		String run = start(workflow);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(ofTheCrashedProcess.numberOf(run)).as("the held job messages of the run")
				.isEqualTo(1));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run before the crash")
			.containsEntry("state", "waiting");
		return run;
	}

	private String aWorkflowWithWait() {
		ObjectNode workflow = WorkflowFixture.withASequence().put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", "wait");
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.toString().replace("https://api.example.com", external.url())));
	}

	private String start(String workflow) {
		return RunRequests
			.runOf(RunRequests.start(instance.mvc(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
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
