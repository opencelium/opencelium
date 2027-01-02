package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.transport.amqp.AmqpConnection;
import io.opencelium.execution.transport.amqp.AmqpConnectionTimer;

import static io.opencelium.core.testsupport.BrokerOfCore.LONGEST_WAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// 2 core instances of 1 installation. The first one is the application of the test class, and it connects first, so RabbitMQ
/// gives it the heartbeats.
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkerListInstancesTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static AmqpConnection connectionOfTheWorkers;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkerListInstancesTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester first;

	@Autowired
	AmqpConnectionTimer connectionOfTheFirst;

	@TempDir
	Path tmp;

	private @Nullable ConfigurableApplicationContext secondInstance;

	private MockMvcTester second;

	/// Each instance accepts the session JWT of the other one.
	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WorkerListInstancesTest.class);
		user = broker.newUser();
		connectionOfTheWorkers = TestWorker.connectionTo(broker, user);
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		connectionOfTheWorkers.close();
		broker.close();
	}

	@BeforeEach
	void connectTheFirstAndThenTheSecondInstance() {
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(first);
		BrokerOfCore.connectWithAQueue(first, admin, broker, user);
		secondInstance = CoreStartup.runAsAnInstance(CLOCK, dataDir, LocalMongo.uriFor(WorkerListInstancesTest.class));
		second = CoreStartup.mvcOf(secondInstance);
		BrokerOfCore.awaitTheState(second, admin, BrokerOfCore.CONNECTED);
	}

	@AfterEach
	void endTheSecondInstance() {
		if (secondInstance != null) {
			secondInstance.close();
		}
	}

	@Test
	void eachInstanceGivesTheSameListAndTheBrokerHas1QueueForThe2Instances() {
		TestWorker worker = TestWorker.in(tmp.resolve("worker"), "worker-1", "1.2.0");
		TestWorker other = TestWorker.in(tmp.resolve("other"), "worker-2", "1.3.0");

		connectionOfTheWorkers.sendHeartbeat(worker.heartbeat(1));
		connectionOfTheWorkers.sendHeartbeat(other.heartbeat(1));

		List<Map<String, Object>> ofTheFirst = await("the 2 workers").atMost(LONGEST_WAIT)
			.until(() -> listOf(first), list -> ids(list).containsAll(List.of(worker.id(), other.id())));
		assertThat(listOf(second)).as("the list of the second instance")
			.containsExactlyInAnyOrderElementsOf(ofTheFirst);
		assertThat(BrokerOfCore.queuesIn(broker)).as("the queues of the installation").hasSize(1);
	}

	@Test
	void theSecondInstanceReadsTheHeartbeatsWhenTheFirstOneLosesItsConnection() {
		TestWorker worker = TestWorker.in(tmp.resolve("worker"), "worker-1", "1.2.0");
		connectionOfTheWorkers.sendHeartbeat(worker.heartbeat(1));
		awaitTheHeartbeatAt(CLOCK.instant(), worker);

		connectionOfTheFirst.stop();
		try {
			CLOCK.advance(Duration.ofMinutes(1));
			connectionOfTheWorkers.sendHeartbeat(worker.heartbeat(2));

			awaitTheHeartbeatAt(CLOCK.instant(), worker);
		}
		finally {
			connectionOfTheFirst.start();
		}
	}

	private void awaitTheHeartbeatAt(Instant time, TestWorker worker) {
		for (MockMvcTester instance : List.of(first, second)) {
			await("the last heartbeat in the list").atMost(LONGEST_WAIT)
				.until(() -> listOf(instance),
						list -> list.stream()
							.anyMatch(entry -> worker.id().equals(entry.get(WorkerRequests.ID))
									&& time.toString().equals(entry.get(WorkerRequests.LAST_HEARTBEAT_AT))));
		}
	}

	private List<Map<String, Object>> listOf(MockMvcTester instance) {
		return WorkerRequests.workersOf(WorkerRequests.list(instance, admin));
	}

	private static List<Object> ids(List<Map<String, Object>> list) {
		return list.stream().map(entry -> entry.get(WorkerRequests.ID)).toList();
	}

}
