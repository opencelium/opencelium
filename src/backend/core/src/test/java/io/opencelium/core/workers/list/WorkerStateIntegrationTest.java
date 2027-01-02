package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.transport.amqp.AmqpConnection;

import static io.opencelium.core.testsupport.WorkerRequests.NEW;
import static io.opencelium.core.testsupport.WorkerRequests.NOT_REACHABLE;
import static io.opencelium.core.testsupport.WorkerRequests.ONLINE;
import static org.assertj.core.api.Assertions.assertThat;

/// The clock of core stands still, so only the test decides how long the last heartbeat is ago.
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkerStateIntegrationTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkerStateIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@TempDir
	Path tmp;

	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WorkerStateIntegrationTest.class);
		user = broker.newUser();
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		broker.close();
	}

	@BeforeEach
	void connectCore() {
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		BrokerOfCore.connectWithAQueue(mvc, admin, broker, user);
	}

	@Test
	void listShowsNotReachable30SecondsAfterTheWorkerStoppedAndOnlineAfterItsNextStart() {
		TestWorker worker = aWorker();
		try (var _ = worker.start(broker, user)) {
			WorkerRequests.awaitTheState(mvc, admin, worker.id(), NEW);
			assertThat(WorkerRequests.add(mvc, admin, worker.id())).as("the add").hasStatus2xxSuccessful();
			WorkerRequests.awaitTheState(mvc, admin, worker.id(), ONLINE);
		}
		awaitThatCoreReadEachHeartbeat();

		CLOCK.advance(Duration.ofSeconds(30));
		assertThat(stateOf(worker)).as("the state 30 seconds after the last heartbeat").isEqualTo(ONLINE);
		CLOCK.advance(Duration.ofSeconds(1));
		assertThat(stateOf(worker)).as("the state 31 seconds after the last heartbeat").isEqualTo(NOT_REACHABLE);

		try (var _ = aWorker().start(broker, user)) {
			WorkerRequests.awaitTheState(mvc, admin, worker.id(), ONLINE);
		}
	}

	private TestWorker aWorker() {
		return TestWorker.in(tmp.resolve("worker"), "worker-1", "1.2.0");
	}

	private Object stateOf(TestWorker worker) {
		return WorkerRequests.stateOf(mvc, admin, worker.id());
	}

	/// RabbitMQ gives the heartbeats to core in their order, so the one of this other worker comes last.
	private void awaitThatCoreReadEachHeartbeat() {
		TestWorker last = TestWorker.in(tmp.resolve("last"), "worker-2", "1.2.0");
		try (AmqpConnection connection = TestWorker.connectionTo(broker, user)) {
			connection.sendHeartbeat(last.heartbeat(1));
			WorkerRequests.awaitTheState(mvc, admin, last.id(), NEW);
		}
	}

}
