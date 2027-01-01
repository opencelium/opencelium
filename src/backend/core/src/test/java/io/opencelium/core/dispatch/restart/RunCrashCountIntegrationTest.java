package io.opencelium.core.dispatch.restart;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.bson.Document;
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

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertStoppedBeforeTheProcessEnded;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertTooManyCrashes;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/// A core instance crashes again and again while the `GET` request of the second node is open, and each later process sends this
/// request again. The application of the test class only reads the run records, because 2 runs of another workflow have its
/// turns.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunCrashCountIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// In this time, an instance that wrongly continues the run sends its request.
	private static final Duration TIME_OF_A_WRONG_REQUEST = Duration.ofSeconds(2);

	private static final String MAX_CRASHES = "runs.max-crashes";

	private static final String CIS = "/cis";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunCrashCountIntegrationTest.class, () -> dataDir);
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
	void startAnInstance() {
		CLOCK.set(START);
		mongo.getCollection("settings").deleteMany(new Document());
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711, \"title\": \"Printer\" }")));
		external.holdAnswersTo(CIS);
		instance = new CoreInstance(CLOCK, dataDir, RunCrashCountIntegrationTest.class);
	}

	@AfterEach
	void endTheInstanceAndTheRequests() {
		instance.close();
		external.release();
	}

	@Test
	void startFailsTheRunWithTooManyCrashesAndSendsNothingWhenTheProcessCrashed3TimesDuringTheRun() {
		String run = startUntilTheOpenRequest();
		crashAndStartUntilTheRequest(2);
		crashAndStartUntilTheRequest(3);
		instance.crash();

		instance.start();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		assertTooManyCrashes(failed, "createCI_1");
		assertThat(failed).as("the run record")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("restarts", 2);
		assertThat(nodesOf(failed).get("getTickets_1")).as("the finished node")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("notify_1", Map.of("state", "not-started"));
		assertSendsNothingAfterTheRequests(1, 3, 0);
	}

	/// The request is open during the stop, so the run does not end before the crash.
	@Test
	void startShowsStoppedWithoutTooManyCrashesWhenAnOpenCeliumUserStoppedTheRunDirectlyBeforeTheThirdCrash() {
		String run = startUntilTheOpenRequest();
		crashAndStartUntilTheRequest(2);
		crashAndStartUntilTheRequest(3);
		RunRequests.stopAsTheDefaultAdmin(instance.mvc(), run);
		instance.crash();

		instance.start();

		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertStoppedBeforeTheProcessEnded(stopped, "createCI_1");
		assertThat(stopped).as("the run record")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:00:00Z"))
			.containsEntry("restarts", 2);
		assertSendsNothingAfterTheRequests(1, 3, 0);
	}

	/// The planned stop and the failed start come after 2 crashes. The request is open during the planned stop, so the next
	/// process sends it again.
	@Test
	void startCountsOnlyTheCrashesWhenAPlannedStopAndAStartThatCoreStopsItselfComeBetweenThem() {
		String run = startUntilTheOpenRequest();
		crashAndStartUntilTheRequest(2);
		crashAndStartUntilTheRequest(3);
		instance.endWithAnOpenRequest();
		assertThatThrownBy(() -> instance.start(() -> {
			throw new IllegalStateException("The last step of the start failed.");
		})).as("the start").hasMessage("The last step of the start failed.");

		instance.start();
		awaitTheRequests(4);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after 2 crashes")
			.containsEntry("state", "running")
			.containsEntry("restarts", 3);
		instance.crash();
		instance.start();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		assertTooManyCrashes(failed, "createCI_1");
		assertThat(failed).as("the run record").containsEntry("restarts", 3);
		assertSendsNothingAfterTheRequests(1, 4, 0);
	}

	/// The setting is 1 at the turn of the first run and 3 at the turn of the second one.
	@Test
	void startFailsOnlyTheRunThatPermits1CrashWhenAnAdminChangedTheSettingAfterItsTurn() {
		SettingsRequests.set(mvc, MAX_CRASHES, "1");
		String first = startUntilTheOpenRequest();
		SettingsRequests.set(mvc, MAX_CRASHES, "null");
		String second = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withAGetAsTheSecondNode(), external);
		awaitTheRequests(2);
		instance.crash();
		external.holdNoLaterAnswerTo(CIS);

		instance.start();

		assertTooManyCrashes(RunRequests.awaitTheEnd(mvc, first), "createCI_1");
		assertThat(RunRequests.awaitTheEnd(mvc, second)).as("the run that permits 3 crashes")
			.containsEntry("state", "completed")
			.containsEntry("restarts", 1);
		assertSendsNothingAfterTheRequests(2, 3, 1);
	}

	/// The run record gets the state of the node later than the external system gets the request.
	private String startUntilTheOpenRequest() {
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withAGetAsTheSecondNode(), external);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("createCI_1"))
				.as("the node with the open request")
				.containsEntry("state", "running"));
		awaitTheRequests(1);
		return run;
	}

	private void crashAndStartUntilTheRequest(int number) {
		instance.crash();
		instance.start();
		awaitTheRequests(number);
	}

	private static void awaitTheRequests(int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(
					() -> assertThat(external.numberOfRequestsTo(CIS)).as("the requests to %s", CIS).isEqualTo(number));
	}

	private static void assertSendsNothingAfterTheRequests(int toTickets, int toCis, int toMessages) {
		await().during(TIME_OF_A_WRONG_REQUEST)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(List.of("/tickets", CIS, "/messages")).extracting(external::numberOfRequestsTo)
				.as("the requests of all processes to /tickets, /cis and /messages")
				.containsExactly(toTickets, toCis, toMessages));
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
