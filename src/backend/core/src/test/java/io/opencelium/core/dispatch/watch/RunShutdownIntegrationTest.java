package io.opencelium.core.dispatch.watch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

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
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.CoreStartup;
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
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertProcessEnded;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertStoppedBeforeTheProcessEnded;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.awaitility.Awaitility.await;

/**
 * An administrator stops a core instance as planned while it executes a run.
 * <ul>
 * <li>The instance waits for the open request before it ends, but 30 seconds at the longest.</li>
 * <li>When the request ends in this time, its node gets the usual result, and no later node starts.</li>
 * <li>When it does not, its node is failed, and the message tells that the external system possibly got the request.</li>
 * <li>The run is failed with {@code process-ended} in the 2 cases. The run record has this end when the instance ended, not
 * minutes later. A run that an OpenCelium user stopped before is {@code stopped}.</li>
 * <li>The instance does not wait for a node that waits before its next try. This node has no open request, so it is failed
 * with the error of its last try.</li>
 * <li>When the database gives no answer, the instance gives up its last writes after 10 seconds. A line in the application
 * log names the run. The run is then failed 6 minutes after its last sign of life at the latest, as after a crash.</li>
 * </ul>
 * Each test starts a core instance of its own on the database of the test class, starts the run through it and closes it. A
 * relay stands between this instance and MongoDB. The application of the test class reads the run record. 2 runs of another
 * workflow have its turns, so only the instance of the test gives a turn. If a test does not say another workflow, it has
 * the 3 {@code request} nodes {@code getTickets_1}, {@code createCI_1} and {@code notify_1} in sequence. The clock of the 2
 * instances moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunShutdownIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/** The external system and the 2 instances are in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/**
	 * In real time, for the end of the application context. An instance waits 10 seconds for its last writes, and then it
	 * closes its connections.
	 */
	private static final Duration LONGEST_CLOSE = Duration.ofSeconds(25);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static final MongoRelay RELAY = new MongoRelay();

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunShutdownIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	private ConfigurableApplicationContext instance;

	private MockMvcTester throughTheInstance;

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
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		instance = CoreStartup.runAsAnInstance(CLOCK, dataDir,
				LocalMongo.uriThrough(RELAY.port(), RunShutdownIntegrationTest.class));
		throughTheInstance = CoreStartup.mvcOf(instance);
	}

	/** The release and the database come first, so the end of the instance does not wait for them. */
	@AfterEach
	void endTheRequestAndTheInstance() {
		external.release();
		RELAY.restore();
		instance.close();
	}

	/** The request of {@code createCI_1} has no response when the 30 seconds are over. */
	@Test
	void closeWaits30SecondsAndLeavesAFailedRunWhenTheOpenRequestDoesNotEnd() {
		external.holdAnswersTo(OBJECTS);
		String run = startThroughTheInstance();
		awaitTheRequestTo(OBJECTS);

		CompletableFuture<Void> close = closeTheInstance();
		assertStaysOpenFor29Seconds(close);
		moveTheClockUntilTheEndOf(close);

		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertProcessEnded(failed, "createCI_1");
		assertThat(nodesOf(failed).get("getTickets_1")).as("the node before the open request")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		external.release();
		await().during(Duration.ofSeconds(1)).atMost(LONGEST_WAIT).untilAsserted(() -> assertNoRequestTo(MESSAGES));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the late response")
			.isEqualTo(failed);
	}

	@Test
	void closeLeavesAFailedLoopWithItsRoundsAndExecutionsWhenTheOpenRequestInARoundDoesNotEnd() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "result": [ { "id": 1, "title": "Printer" }, { "id": 2, "title": "Screen" }, { "id": 3, "title": "Mouse" } ] }
				""")));
		external.server().stubFor(post(urlPathMatching("/objects/.*")).willReturn(okJson("{ \"id\": 9001 }")));
		external.holdAnswersTo("/objects/2");
		String run = startThroughTheInstance(WorkflowFixture.withALoop());
		awaitTheRequestTo("/objects/2");

		CompletableFuture<Void> close = closeTheInstance();
		assertStaysOpenFor29Seconds(close);
		moveTheClockUntilTheEndOf(close);

		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(failed)).as("the errors of the run")
			.allSatisfy(error -> assertThat(error).doesNotContainKey("round"))
			.extracting(error -> error.get("code"), error -> error.get("alias"))
			.containsExactlyInAnyOrder(tuple("process-ended", null), tuple("process-ended", "loop_1"),
					tuple("process-ended", "createCI_1"));
		assertThat(nodesOf(failed).get("loop_1")).as("the LOOP")
			.containsEntry("state", "failed")
			.containsEntry("rounds", Map.of("total", 3, "ended", 1));
		assertThat(nodesOf(failed).get("createCI_1")).as("the node with the open request")
			.containsEntry("state", "failed")
			.containsEntry("executions", Map.of("running", 0, "done", 1, "failed", 1, "stopped", 0));
		assertThat(nodesOf(failed).get("notify_1")).as("the node whose only execution ended")
			.containsEntry("state", "done")
			.containsEntry("executions", Map.of("running", 0, "done", 1, "failed", 0, "stopped", 0));
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("sendReport_1", NOT_STARTED);
	}

	/**
	 * {@code getTickets_1} gets the status code 404 and has the {@code onError} {@code continue}. The engine does not know the
	 * error of the open {@code createCI_1}, but this error still comes before the one of {@code getTickets_1}.
	 */
	@Test
	void closeLeavesTheErrorOfTheNodeThatContinuedAfterTheOneOfTheOpenRequest() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(aResponse().withStatus(404)));
		external.holdAnswersTo(OBJECTS);
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject("/draft/nodes/getTickets_1").put("onError", "continue");
		// Its body reads the response of getTickets_1, which has no body now.
		workflow.withObject("/draft/nodes/createCI_1").remove("request");
		String run = startThroughTheInstance(workflow);
		awaitTheRequestTo(OBJECTS);

		CompletableFuture<Void> close = closeTheInstance();
		assertStaysOpenFor29Seconds(close);
		moveTheClockUntilTheEndOf(close);

		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(failed)).as("the errors of the run")
			.extracting(error -> error.get("code"), error -> error.get("alias"))
			.containsExactly(tuple("process-ended", null), tuple("process-ended", "createCI_1"),
					tuple("status-code", "getTickets_1"));
	}

	/** The clock moves only 29 seconds, so only the end of the request ends the wait of the instance. */
	@Test
	void closeLeavesTheUsualResultOfTheNodeAndAFailedRunWhenTheOpenRequestEndsInThe30Seconds() {
		external.holdAnswersTo(TICKETS);
		String run = startThroughTheInstance();
		awaitTheRequestTo(TICKETS);

		CompletableFuture<Void> close = closeTheInstance();
		assertStaysOpenFor29Seconds(close);
		external.release();
		assertThat(close).as("the end of the instance").succeedsWithin(LONGEST_CLOSE);

		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertProcessEnded(failed);
		assertThat(failed).as("the run record")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:00:29Z")
			.containsEntry("nodes",
					Map.of("getTickets_1",
							Map.of("state", "done", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:00:29Z",
									"statusCode", 200),
							"createCI_1", NOT_STARTED, "notify_1", NOT_STARTED));
		assertNoRequestTo(OBJECTS);
	}

	/** The clock stands still, so an instance that gives the wait of the node its 30 seconds does not end. */
	@Test
	void closeEndsTheWaitBeforeTheNextTryAndLeavesTheErrorOfTheLastTryWhenANodeWaits() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(aResponse().withStatus(503)));
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject("/draft/nodes/createCI_1/retry").put("maxAttempts", 3).put("delaySeconds", 300);
		String run = startThroughTheInstance(workflow);
		awaitTheRequestTo(OBJECTS);

		CompletableFuture<Void> close = closeTheInstance();
		try {
			assertThat(close).as("the end of the instance").succeedsWithin(LONGEST_CLOSE);
		}
		finally {
			// Without this step, the close after the test waits for the end of the 300 seconds.
			CLOCK.set(START.plusSeconds(30));
		}

		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertThat(failed).as("the run record")
			.containsEntry("state", "failed")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z");
		assertThat(errorsOf(failed)).as("the errors of the run")
			.extracting(error -> error.get("code"), error -> error.get("alias"), error -> error.get("statusCode"))
			.containsExactly(tuple("process-ended", null, null), tuple("status-code", "createCI_1", 503));
		assertThat(nodesOf(failed).get("createCI_1")).as("the node after its wait")
			.containsEntry("state", "failed")
			.containsEntry("statusCode", 503);
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertThat(external.server().findAll(anyRequestedFor(urlPathEqualTo(OBJECTS)))).as("the requests of the node")
			.hasSize(1);
	}

	/**
	 * The stop of the OpenCelium user is the first reason. So the end of the process gives only the error of the node whose
	 * request is open after the 30 seconds.
	 */
	@Test
	void closeLeavesAStoppedRunWhenAnOpenCeliumUserStoppedItAndTheOpenRequestDoesNotEnd() {
		external.holdAnswersTo(OBJECTS);
		String run = startThroughTheInstance();
		awaitTheRequestTo(OBJECTS);
		MvcTestResult stop = RunRequests.stop(throughTheInstance, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);
		assertThat(stop).as("the stop of the run").hasStatus(HttpStatus.ACCEPTED);

		CompletableFuture<Void> close = closeTheInstance();
		assertStaysOpenFor29Seconds(close);
		moveTheClockUntilTheEndOf(close);

		Map<String, Object> stopped = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertStoppedBeforeTheProcessEnded(stopped, "createCI_1");
		assertThat(stopped).as("the run record")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:00:00Z"));
		assertThat(nodesOf(stopped)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
	}

	/**
	 * The database gives no answer from before the stop, and the request ends while the instance waits for it. The limit of
	 * the last writes is 10 seconds of real time. A line in the first 5 seconds shows an instance that does not really try
	 * them, and a line after more than 16 seconds shows a longer limit.
	 * <p>
	 * The client of MongoDB needs an answer for its close, so the database comes back after the line. A write from before the
	 * line can come to the database then. So the run record has the end of the run already, or it gets it by the age of its
	 * last sign of life. The test accepts both.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void closeLogsTheRunAndGivesUpItsLastWritesAfter10SecondsWhenTheDatabaseGivesNoAnswer(CapturedOutput output) {
		external.holdAnswersTo(TICKETS);
		String run = startThroughTheInstance();
		awaitTheRequestTo(TICKETS);
		awaitTheOpenNode(run, "getTickets_1");
		RELAY.freeze();

		CompletableFuture<Void> close = closeTheInstance();
		assertStaysOpen(close);
		external.release();
		await().atLeast(Duration.ofSeconds(5))
			.atMost(Duration.ofSeconds(16))
			.untilAsserted(() -> assertThat(linesOfTheLostStates(output)).as("the log lines of the lost states")
				.singleElement(as(STRING))
				.contains(" WARN ", run)
				.doesNotContain("Printer", external.url()));
		RELAY.restore();
		assertThat(close).as("the end of the instance").succeedsWithin(LONGEST_CLOSE);

		CLOCK.set(START.plus(Duration.ofMinutes(6)));
		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(failed)).filteredOn(error -> error.get("alias") == null)
			.extracting(error -> error.get("code"))
			.as("the errors of the full run")
			.containsExactly("process-ended");
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("createCI_1", NOT_STARTED)
			.containsEntry("notify_1", NOT_STARTED);
	}

	private static List<String> linesOfTheLostStates(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("did not write the last states")).toList();
	}

	private CompletableFuture<Void> closeTheInstance() {
		return CompletableFuture.runAsync(instance::close);
	}

	/**
	 * The clock stands still until the instance waits for the request, so its 30 seconds begin at {@link #START}. 1 second
	 * before their end, the instance still waits.
	 */
	private static void assertStaysOpenFor29Seconds(CompletableFuture<Void> close) {
		assertStaysOpen(close);
		CLOCK.set(START.plusSeconds(29));
		assertStaysOpen(close);
	}

	/** In real time. An instance that waits for no request ends in less than these 2 seconds. */
	private static void assertStaysOpen(CompletableFuture<Void> close) {
		await().during(Duration.ofSeconds(2))
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(close).as("the end of the instance during the open request").isNotDone());
	}

	/** The clock moves to 40 seconds at the most, so no read calculates the end of the run from its age. */
	private static void moveTheClockUntilTheEndOf(CompletableFuture<Void> close) {
		await().atMost(LONGEST_CLOSE).until(() -> {
			if (!close.isDone() && CLOCK.instant().isBefore(START.plusSeconds(40))) {
				CLOCK.advance(Duration.ofSeconds(1));
			}
			return close.isDone();
		});
		assertThat(close).as("the end of the instance").isCompleted();
		assertThat(CLOCK.instant()).as("the time at the end of the instance").isAfterOrEqualTo(START.plusSeconds(30));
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

	private static void assertNoRequestTo(String path) {
		assertThat(external.server().findAll(anyRequestedFor(urlPathEqualTo(path)))).as("the requests to %s", path)
			.isEmpty();
	}

	/**
	 * Makes the workflow with a workflow name of its own, and starts it through the instance of the test. Gives the run ID.
	 */
	private String startThroughTheInstance() {
		return startThroughTheInstance(WorkflowFixture.withASequence());
	}

	private String startThroughTheInstance(ObjectNode body) {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				body.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
		return RunRequests.runOf(RunRequests.start(throughTheInstance, sessionJwt, workflow));
	}

	/** Puts the record of the job messages between core and the transport of the application of the test class. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
