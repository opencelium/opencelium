package io.opencelium.core.dispatch.restart;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/// An administrator stops a core instance as planned during a run and starts it again in the same data directory. The
/// application of the test class only reads the run records, because 2 runs of another workflow have its turns. The clock moves
/// only when a test moves it.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunRestartIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// In this time, an instance that wrongly continues a run sends the next request.
	private static final Duration TIME_OF_A_WRONG_REQUEST = Duration.ofSeconds(2);

	private static final String MAX_PARALLEL = "runs.max-parallel";

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunRestartIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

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
	void startAnInstance() {
		CLOCK.set(START);
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711, "title": "Printer" }""")));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "id": 9001 }""").withStatus(201)));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(noContent()));
		instance = new CoreInstance(CLOCK, dataDir, RunRestartIntegrationTest.class);
	}

	@AfterEach
	void endTheInstanceAndTheRequests() {
		instance.close();
		external.release();
	}

	/// The body of `notify_1` has a value of the process that ended. The run record has the time of each node from its own
	/// process, and the log of the 2 processes names no run as lost.
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void startCompletesTheRunWithItsNextNodeWhenTheProcessEndedAsPlannedDuringANode(CapturedOutput output) {
		String run = startUntilTheRequestTo(OBJECTS);
		CLOCK.set(START.plusSeconds(5));
		instance.endDuringTheRequestTo(OBJECTS, external);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record without a process")
			.containsEntry("state", "running")
			.containsEntry("restarts", 0);
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:01:00Z")
			.containsEntry("restarts", 1)
			.containsEntry("errors", List.of())
			.containsEntry("nodes",
					Map.of("getTickets_1", done("2030-01-02T02:00:00Z", "2030-01-02T02:00:00Z", 200), "createCI_1",
							done("2030-01-02T02:00:00Z", "2030-01-02T02:00:05Z", 201), "notify_1",
							done("2030-01-02T02:01:00Z", "2030-01-02T02:01:00Z", 204)));
		assertRequests(1, 1, 1);
		external.server()
			.verify(1, postRequestedFor(urlPathEqualTo(MESSAGES))
				.withRequestBody(equalToJson("{ \"text\": \"CI 9001\" }")));
		assertThat(output.getAll().lines()).as("the log lines that name the run as a problem")
			.noneMatch(line -> line.contains(run) && (line.contains(" WARN ") || line.contains(" ERROR ")));
		assertThat(output.getAll()).as("the application log").doesNotContain("Printer");
	}

	@Test
	void startCountsEachContinuationAndExecutesEachNode1TimeWhenTheProcessEnds2TimesDuringTheRun() {
		String run = startUntilTheRequestTo(TICKETS);
		instance.endDuringTheRequestTo(TICKETS, external);

		external.holdAnswersTo(OBJECTS);
		instance.start();
		awaitTheRequestTo(OBJECTS);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the first start")
			.containsEntry("state", "running")
			.containsEntry("restarts", 1);
		instance.endDuringTheRequestTo(OBJECTS, external);
		instance.start();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("restarts", 2);
		assertRequests(1, 1, 1);
	}

	/// An open `GET` goes out again after the start, so the 2 requests that the external system holds show 2 open runs.
	@Test
	void startContinuesAllSavedRunsTogetherAndNoNewRunWhenTheyAreMoreThanTheSetting() {
		external.holdAnswersTo(TICKETS);
		String first = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		String second = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		awaitRequests(2, TICKETS);
		instance.endWithAnOpenRequest();
		SettingsRequests.set(mvc, MAX_PARALLEL, "1");
		try {
			instance.start();
			awaitRequests(4, TICKETS);
			String next = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);

			await().during(TIME_OF_A_WRONG_REQUEST)
				.atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(external.numberOfRequestsTo(TICKETS))
					.as("the requests while the 2 saved runs are open")
					.isEqualTo(4));
			assertThat(RunRequests.readAsTheDefaultAdmin(mvc, next)).as("the run after the 2 saved runs")
				.containsEntry("state", "waiting");
			external.release();
			assertThat(List.of(first, second)).allSatisfy(
					run -> assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record of a saved run")
						.containsEntry("state", "completed")
						.containsEntry("restarts", 1));
			assertThat(RunRequests.awaitTheEnd(mvc, next)).as("the run record of the next run")
				.containsEntry("state", "completed")
				.containsEntry("restarts", 0);
		}
		finally {
			SettingsRequests.set(mvc, MAX_PARALLEL, "20");
		}
	}

	/// The process of such a start ends at once, and a request of it would be lost.
	@Test
	void startSendsNothingAndTheNextStartContinuesTheRunWhenTheStartFailsAtItsLastStep() {
		String run = startUntilTheRequestTo(TICKETS);
		instance.endDuringTheRequestTo(TICKETS, external);

		assertThatThrownBy(() -> instance.start(() -> {
			assertSendsNothingTo(OBJECTS);
			throw new IllegalStateException("The last step of the start failed.");
		})).as("the start").hasMessage("The last step of the start failed.");
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the start that failed")
			.containsEntry("state", "running")
			.containsEntry("restarts", 0);

		instance.start();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("restarts", 1);
		assertRequests(1, 1, 1);
	}

	/// Without the run record, the instance does not know if an OpenCelium user stopped the run.
	@Test
	void startSendsNothingUntilTheDatabaseAnswersWhenTheDatabaseIsLostAtTheEndOfTheStart() {
		String run = startUntilTheRequestTo(TICKETS);
		instance.endDuringTheRequestTo(TICKETS, external);

		instance.start(() -> instance.relay().cut());

		assertSendsNothingTo(OBJECTS);
		instance.relay().restore();
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("restarts", 1);
		assertRequests(1, 1, 1);
	}

	/// The external system holds its answer to this request.
	private String startUntilTheRequestTo(String path) {
		external.holdAnswersTo(path);
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		awaitTheRequestTo(path);
		return run;
	}

	private static Map<String, Object> done(String startedAt, String endedAt, int statusCode) {
		return Map.of("state", "done", "startedAt", startedAt, "endedAt", endedAt, "statusCode", statusCode);
	}

	private static void awaitTheRequestTo(String path) {
		awaitRequests(1, path);
	}

	private static void awaitRequests(int number, String path) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(
					() -> assertThat(external.numberOfRequestsTo(path)).as("the requests to %s", path).isEqualTo(number));
	}

	private static void assertSendsNothingTo(String path) {
		await().during(TIME_OF_A_WRONG_REQUEST)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(external.numberOfRequestsTo(path)).as("the requests to %s", path).isZero());
	}

	private static void assertRequests(int toTickets, int toObjects, int toMessages) {
		assertThat(List.of(TICKETS, OBJECTS, MESSAGES)).extracting(external::numberOfRequestsTo)
			.as("the requests of all processes to /tickets, /objects and /messages")
			.containsExactly(toTickets, toObjects, toMessages);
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
