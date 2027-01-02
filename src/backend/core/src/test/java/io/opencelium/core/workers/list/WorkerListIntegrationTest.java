package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.heartbeat.HeartbeatSender;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fake.BrokerRelay;
import io.opencelium.execution.transport.amqp.AmqpConnection;

import static io.opencelium.core.testsupport.BrokerOfCore.LONGEST_WAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.awaitility.Awaitility.await;

/// A worker shows in the worker list after its first heartbeat, without a step of an admin.
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkerListIntegrationTest {

	/// Later than the clock of the computer, by which the database deletes a worker after its end time. The workers send the
	/// time of the computer as their number.
	private static final String NOW = "2030-01-02T02:00:00Z";

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static AmqpConnection connectionOfTheWorkers;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkerListIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return new MutableClock(Instant.parse(NOW));
	}

	@Autowired
	MockMvcTester mvc;

	@TempDir
	Path tmp;

	/// The list also has the workers of the other tests.
	private final String name = "Worker (München) " + UUID.randomUUID();

	private final List<HeartbeatSender> senders = new ArrayList<>();

	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WorkerListIntegrationTest.class);
		user = broker.newUser();
		connectionOfTheWorkers = TestWorker.connectionTo(broker, user);
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		connectionOfTheWorkers.close();
		broker.close();
	}

	@BeforeEach
	void connectCore() {
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		BrokerOfCore.connect(mvc, admin, broker, user);
	}

	@AfterEach
	void stopTheWorkers() {
		senders.forEach(HeartbeatSender::stop);
	}

	@Test
	void listGivesTheWorkerAsNewWithItsNameItsVersionAndTheTimeOfCoreWhenItStarts() {
		TestWorker worker = TestWorker.in(tmp.resolve("worker"), name, "1.2.0");

		start(worker);

		assertThat(awaitTheWorkersNamed(name, 1)).containsExactly(Map.of(WorkerRequests.ID, worker.id(),
				WorkerRequests.NAME, name, WorkerRequests.VERSION, "1.2.0", WorkerRequests.STATE, "new",
				WorkerRequests.LAST_HEARTBEAT_AT, NOW));
	}

	@Test
	void listGives2NewEntriesWhen2WorkersHaveTheSameName() {
		TestWorker first = TestWorker.in(tmp.resolve("first"), name, "1.2.0");
		TestWorker second = TestWorker.in(tmp.resolve("second"), name, "1.2.0");

		start(first);
		start(second);

		assertThat(awaitTheWorkersNamed(name, 2)).allSatisfy(
				entry -> assertThat(entry).containsEntry(WorkerRequests.STATE, "new"))
			.extracting(entry -> entry.get(WorkerRequests.ID))
			.containsExactlyInAnyOrder(first.id(), second.id());
	}

	/// The keys identify a worker, and not its name.
	@Test
	void listKeepsOneEntryWithTheNewNameAndVersionWhenTheWorkerStartsAgainWithThem() {
		TestWorker worker = TestWorker.in(tmp.resolve("worker"), name, "1.2.0");
		HeartbeatSender firstStart = start(worker);
		awaitTheWorkersNamed(name, 1);
		firstStart.stop();

		String newName = "new " + name;
		start(TestWorker.in(tmp.resolve("worker"), newName, "1.3.0"));

		assertThat(awaitTheWorkersNamed(newName, 1).getFirst()).containsEntry(WorkerRequests.ID, worker.id())
			.containsEntry(WorkerRequests.VERSION, "1.3.0");
		assertThat(workersNamed(name)).as("the entries with the old name").isEmpty();
	}

	@Test
	void brokerKeepsAtMost1000HeartbeatsFor10SecondsInTheOneQueueOfTheInstallation() {
		Map<String, Map<String, Object>> queues = broker.queues();

		List<String> ofCore = BrokerOfCore.queuesIn(broker);
		assertThat(ofCore).as("the queues of core").singleElement().asString()
			.matches("opencelium\\.heartbeats\\.[0-9a-f]{64}");
		assertThat(queues.get(ofCore.getFirst())).as("the arguments of the queue")
			.containsEntry("x-max-length", 1_000)
			.containsEntry("x-message-ttl", 10_000)
			.containsEntry("x-single-active-consumer", true)
			.as("the end of the queue 1 hour after its last reader")
			.containsEntry("x-expires", 3_600_000);
	}

	/// A queue that refuses a message when it is full makes the send of each worker of each installation on the broker fail.
	@Test
	void workersSendWithoutAFailureWhileTheQueueIsFullAndTheListHasTheNextHeartbeatAfterTheReturnOfCore() {
		TestWorker worker = TestWorker.in(tmp.resolve("worker"), name, "1.2.0");
		BrokerOfCore.remove(mvc, admin);
		try (BrokerRelay relay = new BrokerRelay(broker.host(), broker.port())) {
			BrokerOfCore.set(mvc, admin, broker, relay.host(), relay.port(), user);
			BrokerOfCore.awaitTheState(mvc, admin, BrokerOfCore.CONNECTED);
			assertThat(BrokerOfCore.queuesIn(broker)).as("the queues of core").hasSize(1);
			relay.cut();
			BrokerOfCore.awaitTheState(mvc, admin, "not-reachable");

			// At the same time, because a heartbeat stays only 10 seconds in the queue.
			assertThatNoException().isThrownBy(() -> LongStream.rangeClosed(1, 1_100)
				.parallel()
				.forEach(number -> connectionOfTheWorkers.sendHeartbeat(worker.heartbeat(number))));

			relay.restore();
			BrokerOfCore.awaitTheState(mvc, admin, BrokerOfCore.CONNECTED);
			TestWorker next = TestWorker.in(tmp.resolve("next"), "next " + name, "1.2.0");
			connectionOfTheWorkers.sendHeartbeat(next.heartbeat(1));
			awaitTheWorkersNamed(next.name(), 1);
			BrokerOfCore.remove(mvc, admin);
		}
	}

	/// The user has the 3 permissions for the exchange, so only the queue can be the reason.
	@ParameterizedTest
	@ValueSource(strings = { "configure", "write", "read" })
	void listGivesLoginRefusedWhenTheBrokerUserHasNoPermissionForTheQueueOfCore(String permission) {
		BrokerUser limited = broker.newUserWithoutPermission();
		broker.refuseForTheQueuesOfHeartbeats(limited, permission);
		BrokerOfCore.remove(mvc, admin);

		BrokerOfCore.set(mvc, admin, broker, broker.host(), broker.port(), limited);

		assertThat(BrokerOfCore.awaitTheAnswerOfTheBroker(mvc, admin)).isEqualTo("login-refused");
	}

	private HeartbeatSender start(TestWorker worker) {
		HeartbeatSender sender = worker.startSender(connectionOfTheWorkers);
		senders.add(sender);
		return sender;
	}

	private List<Map<String, Object>> awaitTheWorkersNamed(String workerName, int number) {
		return await("the workers in the list").atMost(LONGEST_WAIT)
			.until(() -> workersNamed(workerName), workers -> workers.size() == number);
	}

	private List<Map<String, Object>> workersNamed(String workerName) {
		return WorkerRequests.workersOf(WorkerRequests.list(mvc, admin))
			.stream()
			.filter(entry -> workerName.equals(entry.get(WorkerRequests.NAME)))
			.toList();
	}

}
