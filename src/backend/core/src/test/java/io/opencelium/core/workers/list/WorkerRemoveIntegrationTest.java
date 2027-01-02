package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.transport.amqp.AmqpConnection;

import static io.opencelium.core.testsupport.WorkerRequests.NEW;
import static io.opencelium.core.testsupport.WorkerRequests.ONLINE;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkerRemoveIntegrationTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final Duration A_SECOND = Duration.ofSeconds(1);

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static AmqpConnection connectionOfTheWorkers;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkerRemoveIntegrationTest.class, () -> dataDir);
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
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@TempDir
	Path tmp;

	/// The list also has the workers of the other tests, and core refuses 2 workers with 1 name.
	private final String name = "worker " + UUID.randomUUID();

	private TestWorker worker;

	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WorkerRemoveIntegrationTest.class);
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
		BrokerOfCore.connectWithAQueue(mvc, admin, broker, user);
		worker = TestWorker.in(tmp.resolve("worker"), name, "1.2.0");
	}

	@Test
	void listDoesNotShowANewWorkerWhenAnAdminRemovesIt() {
		send(worker.heartbeat(1));

		assertThat(remove()).as("the remove").hasStatus2xxSuccessful();

		assertThat(WorkerRequests.entryOf(mvc, admin, worker.id())).as("the entry after the remove").isEmpty();
	}

	/// Core keeps nothing of the worker, so it also takes a heartbeat with a lower number than the last one.
	@Test
	void listDoesNotShowAnAddedWorkerWhenAnAdminRemovesItAndThenShowsItAsNewWithEachNumber() {
		send(worker.heartbeat(8));
		assertThat(add()).as("the add").hasStatus2xxSuccessful();
		send(worker.heartbeat(9, BrokerOfCore.coreIdIn(broker)));
		assertThat(stateOfTheWorker()).as("the state before the remove").isEqualTo(ONLINE);

		assertThat(remove()).as("the remove").hasStatus2xxSuccessful();
		assertThat(WorkerRequests.entryOf(mvc, admin, worker.id())).as("the entry after the remove").isEmpty();

		send(worker.heartbeat(1, BrokerOfCore.coreIdIn(broker)));
		assertThat(stateOfTheWorker()).as("the state after the next heartbeat").isEqualTo(NEW);
	}

	/// The worker still keeps the public key of this core, so it needs no second message after the second add.
	@Test
	void listShowsTheRemovedWorkerAsNewWhileItSendsItsHeartbeatAndAsOnlineWhenAnAdminAddsItAgain() {
		try (var _ = worker.start(broker, user)) {
			awaitTheState(NEW);
			assertThat(add()).as("the first add").hasStatus2xxSuccessful();
			awaitTheState(ONLINE);

			assertThat(remove()).as("the remove").hasStatus2xxSuccessful();
			awaitTheState(NEW);

			assertThat(add()).as("the second add").hasStatus2xxSuccessful();
			assertThat(stateOfTheWorker()).as("the state directly after the second add").isEqualTo(ONLINE);
		}
	}

	@Test
	void coreLogsTheUsernameAndTheWorkerNameWhenAnAdminRemovesAWorker(CapturedOutput output) {
		LoggedInUser otherAdmin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		String username = LoginRequests.usernameOf(mongo, otherAdmin);
		send(worker.heartbeat(1));

		assertThat(WorkerRequests.remove(mvc, otherAdmin.sessionJwt(), worker.id())).as("the remove")
			.hasStatus2xxSuccessful();

		assertThat(output.getAll().lines().filter(line -> line.contains(username) && line.contains(name)))
			.as("the log lines with the username and the worker name")
			.singleElement()
			.asString()
			.endsWith(" the worker " + worker.id() + " with the name " + name + ".");
	}

	private MvcTestResult add() {
		return WorkerRequests.add(mvc, admin, worker.id());
	}

	private MvcTestResult remove() {
		return WorkerRequests.remove(mvc, admin, worker.id());
	}

	private Object stateOfTheWorker() {
		return WorkerRequests.stateOf(mvc, admin, worker.id());
	}

	private void awaitTheState(String state) {
		WorkerRequests.awaitTheState(mvc, admin, worker.id(), state);
	}

	/// Waits until core has the heartbeat. The clock moves before each one, so each one has its own time.
	private void send(byte[] heartbeat) {
		CLOCK.advance(A_SECOND);
		connectionOfTheWorkers.sendHeartbeat(heartbeat);
		WorkerRequests.awaitTheHeartbeatAt(mvc, admin, worker.id(), CLOCK.instant());
	}

}
