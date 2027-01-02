package io.opencelium.core.dispatch.worker;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fake.BrokerRelay;
import io.opencelium.execution.transport.amqp.AmqpConnection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// At its latest start time, a run without a turn fails with `start-too-late`, and the message names the reason of its wait
/// at that time. When core examines the run more than 1 minute later, it does not know this reason, and the message names
/// none. A late run has the latest start time 02:01:00. The clock of core moves only when a test moves it.
@MongoIntegrationTest
@AutoConfigureMockMvc
class WaitReasonEndIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final Instant LATEST_START_TIME = Instant.parse("2030-01-02T02:01:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final String MAX_WAIT = "runs.max-wait-minutes";

	private static final String BROKER_NOT_REACHABLE = "broker-not-reachable";

	private static final String NO_WORKER = "no-worker";

	private static final String NO_FREE_PLACE = "no-free-place";

	/// In this time, core examines its run queue again, also without a start and without an end of a run.
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static AmqpConnection connectionOfTheWorkers;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WaitReasonEndIntegrationTest.class, () -> dataDir);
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

	@TempDir
	Path tmp;

	private BrokerRelay relay;

	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WaitReasonEndIntegrationTest.class);
		user = broker.newUser();
		connectionOfTheWorkers = TestWorker.connectionTo(broker, user);
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		connectionOfTheWorkers.close();
		broker.close();
	}

	@BeforeEach
	void startWithoutABrokerAndWithoutAWorker() {
		CLOCK.set(START);
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("workers").deleteMany(new Document());
		relay = new BrokerRelay(broker.host(), broker.port());
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
	}

	/// The runs first: without a broker, they would get a turn.
	@AfterEach
	void removeTheWaitingRunsAndTheBroker() {
		StoredRuns.removeEachWithoutATurn(mongo);
		jobMessages.reset();
		BrokerOfCore.remove(mvc, admin);
		relay.close();
	}

	/// No request reads the late run before its end is in the database. After the remove of the broker, no reason of a wait
	/// applies any more, so only the stored end can give it.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { BROKER_NOT_REACHABLE, NO_WORKER, NO_FREE_PLACE })
	void readKeepsStartTooLateWithTheReasonOfTheLatestStartTimeWhenAnAdminRemovesTheBrokerLater(String reason) {
		TestWorker worker = TestWorker.in(tmp, "srv-7.internal", "1.2.0");
		startToWaitFor(reason, worker);
		String late = startWithALongestWaitOf1Minute();
		String later = start();

		if (reason.equals(NO_FREE_PLACE)) {
			sendTheNextHeartbeatAt(Instant.parse("2030-01-02T02:00:45Z"), worker);
		}
		CLOCK.set(LATEST_START_TIME);

		awaitTheStoredEndOf(late);
		assertThat(read(later)).as("the run with a later latest start time")
			.containsEntry("state", "waiting")
			.containsEntry("waitReason", reason);
		BrokerOfCore.remove(mvc, admin);
		assertThat(RunRequests.awaitTheEnd(mvc, later)).as("the run with a later latest start time after the remove")
			.containsEntry("state", "completed");
		Map<String, Object> failed = read(late);
		assertStartedTooLate(failed);
		assertThat(messageOf(failed)).as("the message of the error")
			.contains(reason)
			.doesNotContain(otherReasonsThan(reason))
			.doesNotContain(worker.name(), worker.id(), relay.host(), broker.virtualHost(), user.name());
	}

	/// 02:02:00 is 1 minute after the latest start time, the last moment at which the message names the reason. The database
	/// refuses each write of a run record during the first read.
	@ParameterizedTest(name = "at {0}")
	@ValueSource(strings = { "2030-01-02T02:01:00Z", "2030-01-02T02:02:00Z" })
	void readGivesTheReasonBeforeCoreWroteTheEndAndTheSameRunAfterTheWrite(Instant examinedAt) {
		startToWaitFor(NO_WORKER, TestWorker.in(tmp, "worker-1", "1.2.0"));
		String late = startWithALongestWaitOf1Minute();

		Map<String, Object> calculated;
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			CLOCK.set(examinedAt);
			calculated = read(late);
			assertThat(StoredRuns.find(mongo, late)).as("the stored run without the write")
				.containsEntry("state", "waiting");
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		assertStartedTooLate(calculated);
		assertThat(messageOf(calculated)).as("the message of the error").contains(NO_WORKER);
		awaitTheStoredEndOf(late);
		assertThat(read(late)).as("the run record after the write").isEqualTo(calculated);
	}

	/// 2 other runs have the 2 turns of core, so the run waits for core and for no worker.
	@Test
	void readGivesStartTooLateWithoutAReasonWhenTheSettingsHaveNoBroker() {
		RunRequests.holdTheTurns(mvc, jobMessages);
		String late = startWithALongestWaitOf1Minute();

		CLOCK.set(LATEST_START_TIME);

		Map<String, Object> failed = read(late);
		assertStartedTooLate(failed);
		assertNamesNoReason(failed);
	}

	/// The broker of 02:02:00.001 is not the reason of the wait until 02:01:00: 2 other runs had the 2 turns of core.
	@Test
	void readGivesStartTooLateWithoutAReasonWhenCoreExaminesTheRunMoreThan1MinuteAfterItsLatestStartTime() {
		RunRequests.holdTheTurns(mvc, jobMessages);
		String late = startWithALongestWaitOf1Minute();

		CLOCK.set(Instant.parse("2030-01-02T02:02:00.001Z"));
		BrokerOfCore.set(mvc, admin, broker, relay.host(), relay.port(), user);

		Map<String, Object> failed = read(late);
		assertStartedTooLate(failed);
		assertNamesNoReason(failed);
		jobMessages.letGo();
		awaitTheStoredEndOf(late);
		assertThat(read(late)).as("the run record after the write").isEqualTo(failed);
	}

	private void startToWaitFor(String reason, TestWorker worker) {
		if (reason.equals(BROKER_NOT_REACHABLE)) {
			relay.cut();
		}
		BrokerOfCore.set(mvc, admin, broker, relay.host(), relay.port(), user);
		if (!reason.equals(BROKER_NOT_REACHABLE)) {
			BrokerOfCore.awaitTheState(mvc, admin, BrokerOfCore.CONNECTED);
		}
		if (reason.equals(NO_FREE_PLACE)) {
			worker.becomeOnline(mvc, admin, broker, connectionOfTheWorkers);
		}
	}

	/// Else the worker is not `online` any more at the latest start time.
	private void sendTheNextHeartbeatAt(Instant time, TestWorker worker) {
		CLOCK.set(time);
		connectionOfTheWorkers.sendHeartbeat(worker.heartbeat(3, BrokerOfCore.coreIdIn(broker)));
		WorkerRequests.awaitTheHeartbeatAt(mvc, admin, worker.id(), time);
	}

	private void awaitTheStoredEndOf(String run) {
		await("the stored end of the run").atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.find(mongo, run)).containsEntry("state", "failed")
				.containsEntry("endedAt", Date.from(LATEST_START_TIME)));
	}

	private static void assertStartedTooLate(Map<String, Object> run) {
		assertThat(run).as("the run after its latest start time")
			.containsEntry("state", "failed")
			.containsEntry("endedAt", LATEST_START_TIME.toString())
			.containsEntry("waitReason", null);
		assertThat(RunAssertions.singleErrorOf(run)).as("the error").containsEntry("code", "start-too-late");
	}

	private static void assertNamesNoReason(Map<String, Object> run) {
		assertThat(messageOf(run)).as("the message of the error")
			.doesNotContain(BROKER_NOT_REACHABLE, NO_WORKER, NO_FREE_PLACE);
	}

	private static String messageOf(Map<String, Object> run) {
		return (String) RunAssertions.singleErrorOf(run).get("message");
	}

	private static String[] otherReasonsThan(String reason) {
		return Stream.of(BROKER_NOT_REACHABLE, NO_WORKER, NO_FREE_PLACE)
			.filter(other -> !other.equals(reason))
			.toArray(String[]::new);
	}

	/// Each other run has the default of 60 minutes.
	private String startWithALongestWaitOf1Minute() {
		SettingsRequests.set(mvc, MAX_WAIT, "1");
		String run = start();
		SettingsRequests.set(mvc, MAX_WAIT, "null");
		return run;
	}

	private String start() {
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, admin,
				WorkflowFixture.withoutARequest().put("name", "Count " + UUID.randomUUID()).toString()));
		return RunRequests.runOf(RunRequests.start(mvc, admin, workflow));
	}

	private Map<String, Object> read(String run) {
		return RunRequests.readAsTheDefaultAdmin(mvc, run);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
