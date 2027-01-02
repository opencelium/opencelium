package io.opencelium.core.monitoring.record;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertDowntimeTooLong;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/**
 * A read calculates 2 ends of a run from the time: {@code downtime-too-long} for a run whose process does not come back, and
 * {@code start-too-late} for a run without a turn. Core also writes these ends into the database when it examines the run
 * queue. So the workflow of such a run has no open run any more, and with the choice {@code wait}, its next run starts.
 * <ul>
 * <li>The first end comes 24 hours after the last sign of life, which is the default of the longest downtime. Until then, the
 * run is open, also when it did not start and its latest start time is over.</li>
 * <li>The write changes nothing for a reader: the run record is the same before and after it.</li>
 * </ul>
 * A test takes a run record away from the process of the run, as a crash does. To read a run record before the write of its
 * end, a test lets the database refuse each write for a short time. The clock of the application stands at 02:00:00 and
 * moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class CalculatedEndIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	/** The run that waits for a lost one starts here, so that its latest start time is after the end of the lost one. */
	private static final Instant HALF_AN_HOUR_BEFORE_THE_END = Instant.parse("2030-01-03T01:30:00Z");

	private static final String MAX_WAIT = "runs.max-wait-minutes";

	/** In this time, core examines its run queue again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** In this time, core would give a turn that it must not give. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	private static final String TICKETS = "/tickets";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, CalculatedEndIntegrationTest.class, () -> dataDir);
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

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockTheDataAndTheFakes() {
		CLOCK.set(Instant.parse(START));
		StoredRuns.removeEach(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
	}

	@AfterEach
	void letEachRunEnd() {
		external.release();
		jobMessages.letGo();
	}

	/** The crash is during the first request of the run, so the last sign of life is from 02:00:00. */
	@Test
	void theDatabaseGetsDowntimeTooLongAndTheNextRunStartsWhenTheLastSignOfLifeOfTheOpenRunIs24HoursOld() {
		String workflow = make(withWait(aRequestToTheTickets()));
		external.holdAnswersTo(TICKETS);
		String started = start(workflow);
		awaitTheOpenRequestOf(started);
		String lost = StoredRuns.loseTheProcessOf(mongo, started);
		external.release();
		CLOCK.set(HALF_AN_HOUR_BEFORE_THE_END);
		String next = startALaterRun(workflow);
		assertWaits(next);

		CLOCK.set(Instant.parse("2030-01-03T01:59:59.999Z"));
		awaitALookIntoTheRunQueue();
		assertWaits(next);
		assertThat(StoredRuns.find(mongo, lost)).as("the stored run before the 24 hours")
			.containsEntry("state", "running");
		Map<String, Object> calculated = readBeforeTheWriteAt("2030-01-03T02:00:01Z", lost);

		assertDowntimeTooLong(calculated, "getTickets_1");
		assertThat(calculated).as("the calculated end").containsEntry("endedAt", START);
		awaitTheStoredEnd(lost, START);
		assertThat(read(lost)).as("the run record after the write").isEqualTo(calculated);
		assertCompletes(next);
		assertThat(read(next)).as("the next run").containsEntry("startedAt", "2030-01-03T02:00:01Z");
	}

	/**
	 * The crash is between the turn at 02:00:00 and the start of the run, whose latest start time is 02:01:00. From the turn
	 * on, only the last sign of life ends the run.
	 */
	@Test
	void theDatabaseGetsDowntimeTooLongAndNotStartTooLateWhenTheProcessIsLostBetweenTheTurnAndTheStartOfTheRun() {
		String workflow = make(withWait(WorkflowFixture.withoutARequest()));
		jobMessages.hold();
		String atItsTurn = startWithALongestWaitOf1Minute(workflow);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.held()).as("the held job messages").isEqualTo(1));
		String lost = StoredRuns.loseTheProcessOf(mongo, atItsTurn);
		jobMessages.letGo();
		CLOCK.set(HALF_AN_HOUR_BEFORE_THE_END);
		String next = startALaterRun(workflow);

		CLOCK.set(Instant.parse("2030-01-03T01:59:59.999Z"));
		awaitALookIntoTheRunQueue();
		assertWaits(next);
		assertThat(read(lost)).as("the run without a start before the 24 hours").containsEntry("state", "waiting");
		Map<String, Object> calculated = readBeforeTheWriteAt("2030-01-03T02:00:01Z", lost);

		assertDowntimeTooLong(calculated);
		awaitTheStoredEnd(lost, START);
		assertThat(read(lost)).as("the run record after the write").isEqualTo(calculated)
			.containsEntry("startedAt", null);
		assertCompletes(next);
	}

	/**
	 * The late run and the next run wait for the open run of their workflow. The latest start time of the late run is
	 * 02:01:00.
	 */
	@Test
	void theDatabaseGetsStartTooLateAndTheNextRunStartsWhenARunHasNoTurnAtItsLatestStartTime() {
		String workflow = make(withWait(aRequestToTheTickets()));
		external.holdAnswersTo(TICKETS);
		String open = start(workflow);
		awaitTheOpenRequestOf(open);
		String late = startWithALongestWaitOf1Minute(workflow);
		String next = startALaterRun(workflow);
		assertWaits(late);

		Map<String, Object> calculated = readBeforeTheWriteAt("2030-01-02T02:01:00Z", late);

		assertThat(calculated).as("the calculated end")
			.containsEntry("state", "failed")
			.containsEntry("endedAt", "2030-01-02T02:01:00Z");
		assertThat(RunAssertions.singleErrorOf(calculated)).as("the calculated error")
			.containsEntry("code", "start-too-late");
		awaitTheStoredEnd(late, "2030-01-02T02:01:00Z");
		assertThat(read(late)).as("the run record after the write").isEqualTo(calculated);
		assertWaits(next);
		external.release();
		assertCompletes(open);
		assertCompletes(next);
		assertThat(jobMessages.numberOf(late)).as("the job messages of the late run").isZero();
	}

	/** {@code notify_1} ends 30 seconds before the last sign of life, so its end is not the end of the run. */
	@Test
	void theDatabaseGetsTheFailedLoopWithItsRoundsAndExecutionsWhenTheProcessIsLostDuringARound() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "result": [ { "id": 1, "title": "Printer" }, { "id": 2, "title": "Screen" }, { "id": 3, "title": "Mouse" } ] }
				""")));
		external.holdAnswersTo("/objects/2");
		String started = start(make(WorkflowFixture.withALoop()));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(nodesOf(read(started)).get("createCI_1")).as("the node with the open request")
				.containsEntry("executions", Map.of("running", 1, "done", 1, "failed", 0, "stopped", 0)));
		String lastSign = "2030-01-02T02:00:30Z";
		CLOCK.set(Instant.parse(lastSign));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.signOfLifeOf(mongo, started)).as("the last sign of life")
				.isEqualTo(Instant.parse(lastSign)));
		String lost = StoredRuns.loseTheProcessOf(mongo, started);
		external.release();

		Map<String, Object> calculated = readBeforeTheWriteAt("2030-01-03T02:00:31Z", lost);

		assertThat(calculated).as("the calculated end").containsEntry("state", "failed")
			.containsEntry("endedAt", lastSign);
		assertThat(RunAssertions.errorsOf(calculated)).as("the calculated errors")
			.extracting(error -> error.get("code"), error -> error.get("alias"))
			.containsExactlyInAnyOrder(tuple("downtime-too-long", null), tuple("process-ended", "loop_1"),
					tuple("process-ended", "createCI_1"));
		assertThat(nodesOf(calculated)).as("the nodes")
			.containsEntry("loop_1", Map.of("state", "failed", "startedAt", START, "endedAt", lastSign, "rounds",
					Map.of("total", 3, "ended", 1)))
			.containsEntry("createCI_1", Map.of("state", "failed", "startedAt", START, "endedAt", lastSign, "executions",
					Map.of("running", 0, "done", 1, "failed", 1, "stopped", 0)))
			.containsEntry("notify_1", Map.of("state", "done", "startedAt", START, "endedAt", START, "executions",
					Map.of("running", 0, "done", 1, "failed", 0, "stopped", 0)))
			.containsEntry("sendReport_1", Map.of("state", "not-started"));
		awaitALookIntoTheRunQueue();
		awaitTheStoredEnd(lost, lastSign);
		assertThat(read(lost)).as("the run record after the write").isEqualTo(calculated);
	}

	/** Moves the clock to the time and reads the run record, while the database refuses each write of a run record. */
	private Map<String, Object> readBeforeTheWriteAt(String time, String run) {
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			CLOCK.set(Instant.parse(time));
			Map<String, Object> calculated = read(run);
			assertThat(StoredRuns.find(mongo, run)).as("the stored run without the write")
				.doesNotContainEntry("state", "failed");
			return calculated;
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}
	}

	/** The external system got the first request to the tickets, and the run record shows it. */
	private void awaitTheOpenRequestOf(String run) {
		await().atMost(LONGEST_WAIT).untilAsserted(() -> {
			external.server().verify(1, anyRequestedFor(urlPathEqualTo(TICKETS)));
			assertThat(nodesOf(read(run)).get("getTickets_1")).as("the node with the open request")
				.containsEntry("state", "running");
		});
	}

	private void awaitTheStoredEnd(String run, String endedAt) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.find(mongo, run)).as("the stored run after its calculated end")
				.containsEntry("state", "failed")
				.containsEntry("endedAt", Date.from(Instant.parse(endedAt))));
	}

	/** A later run of another workflow gets its turn, so core examined the older runs in the run queue before it. */
	private void awaitALookIntoTheRunQueue() {
		assertCompletes(start(make(WorkflowFixture.withoutARequest())));
	}

	/** The run waits without a turn: no engine has it. */
	private void assertWaits(String run) {
		await().during(TIME_OF_A_WRONG_TURN).atMost(LONGEST_WAIT).untilAsserted(() -> {
			assertThat(read(run)).as("the run during the open run of its workflow").containsEntry("state", "waiting");
			assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero();
		});
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run").containsEntry("state", "completed");
	}

	/** The latest start time of this run is 1 minute after its start. Each other run has the default of 60 minutes. */
	private String startWithALongestWaitOf1Minute(String workflow) {
		SettingsRequests.set(mvc, MAX_WAIT, "1");
		String run = start(workflow);
		SettingsRequests.set(mvc, MAX_WAIT, "null");
		return run;
	}

	/** The start is 1 second after the last one, so the earlier runs come first in the run queue. */
	private String startALaterRun(String workflow) {
		CLOCK.advance(Duration.ofSeconds(1));
		return start(workflow);
	}

	/** The default admin of the setup starts the workflow, also while the transport holds a job message. Gives the run ID. */
	private String start(String workflow) {
		return RunRequests.startDuringAHold(mvc, jobMessages, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
	}

	private Map<String, Object> read(String run) {
		return RunRequests.readAsTheDefaultAdmin(mvc, run);
	}

	/** Makes the workflow of the default admin, which core must keep, and gives its key. */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	private static ObjectNode aRequestToTheTickets() {
		return WorkflowFixture.withNode("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), TICKETS));
	}

	private static ObjectNode withWait(ObjectNode workflow) {
		workflow.putObject("settings").put("secondStart", "wait");
		return workflow;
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
