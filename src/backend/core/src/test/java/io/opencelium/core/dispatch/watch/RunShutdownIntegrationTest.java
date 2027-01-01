package io.opencelium.core.dispatch.watch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static io.opencelium.core.testsupport.CoreInstance.assertStaysOpen;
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
 * <li>The instance waits for the open request before it ends, but 30 seconds at the longest. No later node starts.</li>
 * <li>The run record shows {@code running} after the end of the instance, because the run continues after the next start. A
 * run whose last request ends during the wait gets its usual end.</li>
 * <li>A {@code POST} that is open after the 30 seconds is lost: the external system possibly did the work, so the next start
 * fails the run and sends nothing. A run in an open LOOP continues in its open round.</li>
 * <li>A run that an OpenCelium user stopped before gets its end after the next start.</li>
 * <li>The instance does not wait for a node that waits before its next try.</li>
 * <li>When the database gives no answer, the instance gives up its last writes after 10 seconds. A line in the application
 * log names the run that ended.</li>
 * </ul>
 * Each test starts a core instance of its own on the database of the test class, starts the run through it and ends it. The
 * application of the test class reads the run record. 2 runs of another workflow have its turns, so only the instance of the
 * test gives a turn. If a test does not say another workflow, it has the 3 {@code request} nodes {@code getTickets_1},
 * {@code createCI_1} and {@code notify_1} in sequence. The clock of the 2 instances moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunShutdownIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/** The external system and the 2 instances are in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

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
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		instance = new CoreInstance(CLOCK, dataDir, RunShutdownIntegrationTest.class);
	}

	@AfterEach
	void endTheInstanceAndTheRequest() {
		instance.close();
		external.release();
	}

	/** The request of {@code createCI_1} has no response when the 30 seconds are over. */
	@Test
	void closeWaits30SecondsAndKeepsTheRunOpenWhenTheOpenRequestDoesNotEnd() {
		external.holdAnswersTo(OBJECTS);
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		awaitTheRequestTo(OBJECTS);

		CompletableFuture<Void> close = instance.end();
		assertStaysOpenFor29Seconds(close);
		moveTheClockUntilTheEndOf(close);

		Map<String, Object> open = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertOpen(open);
		external.release();
		await().during(Duration.ofSeconds(1)).atMost(LONGEST_WAIT).untilAsserted(() -> assertNoRequestTo(MESSAGES));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the late response")
			.isEqualTo(open);
	}

	/**
	 * {@code getTickets_1} gets the status code 404 and has the {@code onError} {@code continue}. The error that fails the run
	 * comes before the one of {@code getTickets_1}, which is from before the end of the instance.
	 */
	@Test
	void theNextStartFailsTheRunWithRequestLostAndTheEarlierErrorWhenAPostDoesNotEndInThe30Seconds() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(aResponse().withStatus(404)));
		external.holdAnswersTo(OBJECTS);
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject("/draft/nodes/getTickets_1").put("onError", "continue");
		// Its body reads the response of getTickets_1, which has no body now.
		workflow.withObject("/draft/nodes/createCI_1").remove("request");
		String run = RunRequests.makeAndStart(instance.mvc(), workflow, external);
		awaitTheRequestTo(OBJECTS);
		instance.endWithAnOpenRequest();

		instance.start();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(failed)).as("the errors of the run")
			.extracting(error -> error.get("code"), error -> error.get("alias"))
			.containsExactly(tuple("request-lost", "createCI_1"), tuple("status-code", "getTickets_1"));
		assertThat(nodesOf(failed).get("createCI_1")).as("the node with the lost request").containsEntry("state", "failed");
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertThat(external.numberOfRequestsTo(OBJECTS)).as("the requests of createCI_1").isEqualTo(1);
		assertNoRequestTo(MESSAGES);
	}

	/** The external system answers the request of the second round in the 30 seconds, so no request is lost. */
	@Test
	void theNextStartContinuesInTheOpenRoundAndCompletesTheRunWhenALoopWasOpenAtTheEnd() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "result": [ { "id": 1, "title": "Printer" }, { "id": 2, "title": "Screen" }, { "id": 3, "title": "Mouse" } ] }
				""")));
		external.server().stubFor(post(urlPathMatching("/objects/.*")).willReturn(okJson("{ \"id\": 9001 }")));
		external.server().stubFor(post(urlPathEqualTo("/reports")).willReturn(aResponse().withStatus(204)));
		external.holdAnswersTo("/objects/2");
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withALoop(), external);
		awaitTheRequestTo("/objects/2");
		instance.endDuringTheRequestTo("/objects/2", external);
		Map<String, Object> open = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertOpen(open);
		assertThat(nodesOf(open).get("loop_1")).as("the open LOOP").containsEntry("state", "running");

		instance.start();

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, run);
		assertThat(completed).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of())
			.containsEntry("restarts", 1);
		assertThat(nodesOf(completed).get("loop_1")).as("the LOOP")
			.containsEntry("state", "done")
			.containsEntry("rounds", Map.of("total", 3, "ended", 3));
		assertThat(List.of(TICKETS, "/objects/1", "/objects/2", "/objects/3", MESSAGES, "/reports"))
			.extracting(external::numberOfRequestsTo)
			.as("the requests of the 2 processes to the tickets, to the objects 1, 2 and 3, to the messages and to the reports")
			.containsExactly(1, 1, 1, 1, 3, 1);
	}

	/** The clock moves only 29 seconds, so only the end of the request ends the wait of the instance. */
	@Test
	void closeKeepsTheRunOpenAndStartsNoLaterNodeWhenTheOpenRequestEndsInThe30Seconds() {
		external.holdAnswersTo(TICKETS);
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		awaitTheRequestTo(TICKETS);

		CompletableFuture<Void> close = instance.end();
		assertStaysOpenFor29Seconds(close);
		external.release();
		assertThat(close).as("the end of the instance").succeedsWithin(CoreInstance.LONGEST_END);

		assertOpen(RunRequests.readAsTheDefaultAdmin(mvc, run));
		assertNoRequestTo(OBJECTS);
	}

	@Test
	void closeLeavesTheUsualEndOfTheRunWhenItsLastRequestEndsInThe30Seconds() {
		external.holdAnswersTo(MESSAGES);
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		awaitTheRequestTo(MESSAGES);

		CompletableFuture<Void> close = instance.end();
		assertStaysOpenFor29Seconds(close);
		external.release();
		assertThat(close).as("the end of the instance").succeedsWithin(CoreInstance.LONGEST_END);

		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("endedAt", "2030-01-02T02:00:29Z")
			.containsEntry("errors", List.of())
			.containsEntry("restarts", 0);
	}

	/** The clock stands still, so an instance that gives the wait of the node its 30 seconds does not end. */
	@Test
	void closeEndsTheWaitBeforeTheNextTryAndKeepsTheRunOpenWhenANodeWaits() {
		String run = startUntilTheWaitBeforeTheNextTry();

		assertThat(instance.end()).as("the end of the instance").succeedsWithin(CoreInstance.LONGEST_END);

		Map<String, Object> open = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertOpen(open);
		assertThat(nodesOf(open).get("createCI_1")).as("the node that waits").containsEntry("state", "running");
		assertThat(external.numberOfRequestsTo(OBJECTS)).as("the requests of the node").isEqualTo(1);
		assertNoRequestTo(MESSAGES);
	}

	/** The external system answered the first try, so no request is lost, although the node sends a {@code POST}. */
	@Test
	void theNextStartSendsTheRequestAgainAndCompletesTheRunWhenTheNodeWaitedForItsNextTryAtTheEnd() {
		String run = startUntilTheWaitBeforeTheNextTry();
		assertThat(instance.end()).as("the end of the instance").succeedsWithin(CoreInstance.LONGEST_END);
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "id": 9001 }""").withStatus(201)));

		// The wait before the next try is over, and the last sign of life is less than 6 minutes old.
		CLOCK.set(START.plusSeconds(301));
		instance.start();

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, run);
		assertThat(completed).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of())
			.containsEntry("restarts", 1);
		assertThat(nodesOf(completed).get("createCI_1")).as("the node after its second request")
			.containsEntry("state", "done")
			.containsEntry("repeats", 1);
		assertThat(external.numberOfRequestsTo(TICKETS)).as("the requests of getTickets_1").isEqualTo(1);
		assertThat(external.numberOfRequestsTo(OBJECTS)).as("the requests of createCI_1").isEqualTo(2);
		assertThat(external.numberOfRequestsTo(MESSAGES)).as("the requests of notify_1").isEqualTo(1);
	}

	@Test
	void theNextStartShowsStoppedAndSendsNothingWhenAnOpenCeliumUserStoppedTheRunBeforeTheEnd() {
		external.holdAnswersTo(TICKETS);
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		awaitTheRequestTo(TICKETS);
		MvcTestResult stop = RunRequests.stop(instance.mvc(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);
		assertThat(stop).as("the stop of the run").hasStatus(HttpStatus.ACCEPTED);
		instance.endWithAnOpenRequest();
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the end of the instance")
			.containsEntry("endedAt", null);

		instance.start();

		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertStoppedBeforeTheProcessEnded(stopped, "getTickets_1");
		assertThat(stopped).as("the run record")
			.containsEntry("stop", Map.of("username", "admin", "requestedAt", "2030-01-02T02:00:00Z"));
		assertThat(nodesOf(stopped)).as("the nodes").containsEntry("createCI_1", NOT_STARTED)
			.containsEntry("notify_1", NOT_STARTED);
		assertThat(external.numberOfRequestsTo(TICKETS)).as("the requests of getTickets_1").isEqualTo(1);
		assertNoRequestTo(OBJECTS);
	}

	/**
	 * The database gives no answer from before the stop, and the last request of the run ends while the instance waits for it.
	 * The limit of the last writes is 10 seconds of real time. A line in the first 5 seconds shows an instance that does not
	 * really try them, and a line after more than 16 seconds shows a longer limit.
	 * <p>
	 * The client of MongoDB needs an answer for its close, so the database comes back after the line. A write from before the
	 * line can come to the database then, or the next process gives the end again. The run record shows the same end.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void closeLogsTheEndedRunAndGivesUpItsLastWritesAfter10SecondsWhenTheDatabaseGivesNoAnswer(CapturedOutput output) {
		external.holdAnswersTo(MESSAGES);
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		awaitTheRequestTo(MESSAGES);
		awaitTheOpenNode(run, "notify_1");
		instance.relay().freeze();

		CompletableFuture<Void> close = instance.end();
		assertStaysOpen(close);
		external.release();
		await().atLeast(Duration.ofSeconds(5))
			.atMost(Duration.ofSeconds(16))
			.untilAsserted(() -> assertThat(linesOfTheLostStates(output)).as("the log lines of the lost states")
				.singleElement(as(STRING))
				.contains(" WARN ", run)
				.doesNotContain("Printer", external.url()));
		instance.relay().restore();
		assertThat(close).as("the end of the instance").succeedsWithin(CoreInstance.LONGEST_END);

		instance.start();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record after the next start")
			.containsEntry("state", "completed");
		assertThat(List.of(TICKETS, OBJECTS, MESSAGES)).as("the requests of the 2 processes")
			.allSatisfy(path -> assertThat(external.numberOfRequestsTo(path)).as(path).isEqualTo(1));
	}

	private String startUntilTheWaitBeforeTheNextTry() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(aResponse().withStatus(503)));
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject("/draft/nodes/createCI_1/retry").put("maxAttempts", 3).put("delaySeconds", 300);
		String run = RunRequests.makeAndStart(instance.mvc(), workflow, external);
		awaitTheRequestTo(OBJECTS);
		return run;
	}

	private static List<String> linesOfTheLostStates(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains("did not write the last states")).toList();
	}

	private static void assertOpen(Map<String, Object> run) {
		assertThat(run).as("the run record after the end of the instance")
			.containsEntry("state", "running")
			.containsEntry("endedAt", null)
			.containsEntry("errors", List.of());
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

	/** The clock moves to 40 seconds at the most, so no read calculates the end of the run from its age. */
	private static void moveTheClockUntilTheEndOf(CompletableFuture<Void> close) {
		await().atMost(CoreInstance.LONGEST_END).until(() -> {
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
			.untilAsserted(() -> assertThat(external.numberOfRequestsTo(path)).as("the requests to %s", path).isEqualTo(1));
	}

	/** So the database has each earlier state of the run before the test takes it away. */
	private void awaitTheOpenNode(String run, String alias) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(
					() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get(alias)).as("the open node")
						.containsEntry("state", "running"));
	}

	private static void assertNoRequestTo(String path) {
		assertThat(external.numberOfRequestsTo(path)).as("the requests to %s", path).isZero();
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
