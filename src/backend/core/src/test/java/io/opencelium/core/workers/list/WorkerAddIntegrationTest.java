package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.common.transport.KeyId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fixture.TestCoreKey;
import io.opencelium.execution.transport.amqp.AmqpConnection;
import io.opencelium.execution.transport.amqp.AmqpConnectionTimer;

import static io.opencelium.core.testsupport.BrokerOfCore.LONGEST_WAIT;
import static io.opencelium.core.testsupport.WorkerRequests.NEW;
import static io.opencelium.core.testsupport.WorkerRequests.NOT_REACHABLE;
import static io.opencelium.core.testsupport.WorkerRequests.ONLINE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// An admin adds a worker 1 time. Core then sends its public key to the worker, and the worker is `online` when it keeps it.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkerAddIntegrationTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final Duration A_SECOND = Duration.ofSeconds(1);

	private static final String MESSAGES_FOR_A_WORKER = "opencelium.workers";

	private static final String NAME_NOT_UNIQUE = "worker-name-not-unique";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static AmqpConnection connectionOfTheWorkers;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkerAddIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	AmqpConnectionTimer connectionOfCore;

	@Autowired
	WorkersRepository workers;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@TempDir
	Path tmp;

	/// The list also has the workers of the other tests, and core refuses 2 workers with 1 name.
	private final String prefix = UUID.randomUUID() + " ";

	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WorkerAddIntegrationTest.class);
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
	}

	@Test
	void listShowsTheWorkerAsOnlineWhenAnAdminAddsItAlsoAfterTheNextStartOfTheWorker() {
		TestWorker worker = aWorker("worker", "worker 1");
		try (var _ = worker.start(broker, user)) {
			awaitTheState(worker, NEW);

			assertThat(add(worker)).as("the add").hasStatus2xxSuccessful();

			awaitTheState(worker, ONLINE);
		}
		CLOCK.advance(Duration.ofMinutes(1));

		try (var _ = aWorker("worker", "worker 1").start(broker, user)) {
			WorkerRequests.awaitTheHeartbeatAt(mvc, admin, worker.id(), CLOCK.instant());
			assertThat(stateOf(worker)).as("the state after the next start of the worker").isEqualTo(ONLINE);
		}
	}

	/// The next process of core has only the database and the master key. The application of the class does not read the
	/// heartbeats at this time.
	@Test
	void listShowsTheWorkerAsOnlineAfterTheNextStartOfCore() {
		TestWorker worker = aWorker("worker", "worker 1");
		try (var _ = worker.start(broker, user)) {
			awaitTheState(worker, NEW);
			assertThat(add(worker)).as("the add").hasStatus2xxSuccessful();
			awaitTheState(worker, ONLINE);

			connectionOfCore.stop();
			CLOCK.advance(Duration.ofMinutes(1));
			try (ConfigurableApplicationContext nextProcess = CoreStartup.runAsAnInstance(CLOCK, dataDir,
					LocalMongo.uriFor(WorkerAddIntegrationTest.class))) {
				MockMvcTester next = CoreStartup.mvcOf(nextProcess);

				WorkerRequests.awaitTheHeartbeatAt(next, admin, worker.id(), CLOCK.instant());
				assertThat(WorkerRequests.stateOf(next, admin, worker.id())).as("the state after the next start of core")
					.isEqualTo(ONLINE);
			}
			finally {
				connectionOfCore.start();
			}
		}
	}

	@Test
	void listShowsNotReachableAfterTheAddUntilTheWorkerNamesThisCore() {
		TestWorker worker = aWorker("worker", "worker 1");
		send(worker, worker.heartbeat(1));

		assertThat(add(worker)).as("the add").hasStatus2xxSuccessful();
		assertThat(stateOf(worker)).as("the state directly after the add").isEqualTo(NOT_REACHABLE);

		send(worker, worker.heartbeat(2));
		assertThat(stateOf(worker)).as("the state after a heartbeat without a core ID").isEqualTo(NOT_REACHABLE);
		send(worker, worker.heartbeat(3, TestCoreKey.OTHER.id()));
		assertThat(stateOf(worker)).as("the state after a heartbeat with the ID of another core").isEqualTo(NOT_REACHABLE);

		send(worker, worker.heartbeat(4, BrokerOfCore.coreIdIn(broker)));
		assertThat(stateOf(worker)).as("the state after a heartbeat with the ID of this core").isEqualTo(ONLINE);
	}

	/// With the public key of this core before the add, a worker would never accept the core whose admin adds it.
	@Test
	void coreSendsItsPublicKeyAgainOnlyToAnAddedWorkerThatDoesNotNameThisCore() {
		String coreId = BrokerOfCore.coreIdIn(broker);
		TestWorker added = aWorker("added", "worker 1");
		TestWorker notAdded = aWorker("not-added", "worker 2");
		send(notAdded, notAdded.heartbeat(1));
		send(added, added.heartbeat(1));
		assertThat(add(added)).as("the add").hasStatus2xxSuccessful();
		send(added, added.heartbeat(2));
		await("the exchange for the messages of core").atMost(LONGEST_WAIT)
			.until(() -> broker.hasExchange(MESSAGES_FOR_A_WORKER));
		String ofTheAdded = broker.newQueueFor(added.id(), MESSAGES_FOR_A_WORKER);
		String ofTheNotAdded = broker.newQueueFor(notAdded.id(), MESSAGES_FOR_A_WORKER);
		// After this heartbeat, core is done with the one before it, so its message does not count for the next one.
		send(notAdded, notAdded.heartbeat(2));
		broker.takeMessages(ofTheAdded);

		for (long number = 3; number <= 4; number++) {
			send(added, added.heartbeat(number));

			JsonNode message = awaitAMessageIn(ofTheAdded);
			assertThat(message.propertyNames()).as("the fields of the message").containsExactlyInAnyOrder("format", "publicKey");
			assertThat(message.required("format").intValue()).isEqualTo(1);
			assertThat(KeyId.of(Base64.getDecoder().decode(message.required("publicKey").stringValue())))
				.as("the ID of the public key")
				.isEqualTo(coreId);
		}
		send(notAdded, notAdded.heartbeat(3));
		assertThat(broker.takeMessages(ofTheNotAdded)).as("the messages for the worker that no admin added").isEmpty();

		send(added, added.heartbeat(5, coreId));
		send(added, added.heartbeat(6, coreId));
		assertThat(broker.takeMessages(ofTheAdded)).as("the messages for the worker that names this core").isEmpty();
	}

	static Stream<Arguments> equalNames() {
		return Stream.of(arguments("worker 1", "worker 1"), arguments("worker 1", "Worker 1"),
				arguments("münchen 1", "MÜNCHEN 1"), arguments("straße 1", "STRASSE 1"),
				arguments("M\u00fcnchen 1", "Mu\u0308nchen 1"),
				arguments("worker 1", "\uff57orker 1"), arguments("worker 1", "worker  1"),
				arguments("m\u00fcnchen 1", "MU\u0308NCHEN   1"));
	}

	/// An admin can take each of the 2 names for the other one, and then add the false worker.
	@ParameterizedTest
	@MethodSource("equalNames")
	void addRefusesEachOf2WorkersWhenTheirNamesDifferOnlyInTheCaseTheUnicodeFormOrTheNumberOfSpaces(String name,
			String otherName) {
		TestWorker first = aWorker("first", name);
		TestWorker second = aWorker("second", otherName);
		send(first, first.heartbeat(1));
		send(second, second.heartbeat(1));

		LoginRequests.assertProblem(add(first), HttpStatus.CONFLICT, NAME_NOT_UNIQUE);
		LoginRequests.assertProblem(add(second), HttpStatus.CONFLICT, NAME_NOT_UNIQUE);

		assertThat(List.of(stateOf(first), stateOf(second))).as("the states after the refused adds").containsOnly(NEW);
	}

	static Stream<Arguments> differentNames() {
		return Stream.of(arguments("worker 1", "worker1"), arguments("M\u00fcnchen 1", "Munchen 1"),
				arguments("worker 1", "worker 11"));
	}

	@ParameterizedTest
	@MethodSource("differentNames")
	void addAddsEachOf2WorkersWhenTheirNamesAreDifferent(String name, String otherName) {
		TestWorker first = aWorker("first", name);
		TestWorker second = aWorker("second", otherName);
		send(first, first.heartbeat(1));
		send(second, second.heartbeat(1));

		assertThat(add(first)).as("the add of the first worker").hasStatus2xxSuccessful();
		assertThat(add(second)).as("the add of the second worker").hasStatus2xxSuccessful();

		assertThat(List.of(stateOf(first), stateOf(second))).as("the states after the adds").containsOnly(NOT_REACHABLE);
	}

	@Test
	void addRefusesAWorkerWithANewDataDirectoryUntilAnAdminRemovesItsOldEntry() {
		String coreId = BrokerOfCore.coreIdIn(broker);
		TestWorker old = aWorker("old-data", "worker 1");
		send(old, old.heartbeat(1));
		assertThat(add(old)).as("the add of the old entry").hasStatus2xxSuccessful();
		send(old, old.heartbeat(2, coreId));

		TestWorker withNewData = aWorker("new-data", "WORKER 1");
		send(withNewData, withNewData.heartbeat(1));
		assertThat(stateOf(withNewData)).as("the state with a new data directory").isEqualTo(NEW);
		LoginRequests.assertProblem(add(withNewData), HttpStatus.CONFLICT, NAME_NOT_UNIQUE);
		assertThat(stateOf(old)).as("the state of the old entry after the refused add").isEqualTo(ONLINE);

		assertThat(WorkerRequests.remove(mvc, admin, old.id())).as("the remove of the old entry").hasStatus2xxSuccessful();
		assertThat(add(withNewData)).as("the add after the remove").hasStatus2xxSuccessful();
		send(withNewData, withNewData.heartbeat(2, coreId));
		assertThat(stateOf(withNewData)).as("the state after the add").isEqualTo(ONLINE);
	}

	@Test
	void addChangesNothingWhenAnAdminAddsTheWorkerASecondTime() {
		TestWorker worker = aWorker("worker", "worker 1");
		send(worker, worker.heartbeat(1));
		assertThat(add(worker)).as("the first add").hasStatus2xxSuccessful();
		send(worker, worker.heartbeat(2, BrokerOfCore.coreIdIn(broker)));
		Map<String, Object> before = WorkerRequests.entryOf(mvc, admin, worker.id());
		assertThat(before).as("the entry after the first add").containsEntry(WorkerRequests.STATE, ONLINE);

		assertThat(add(worker)).as("the second add").hasStatus2xxSuccessful();

		assertThat(WorkerRequests.entryOf(mvc, admin, worker.id())).as("the entry after the second add").isEqualTo(before);
	}

	/// A false worker with the name of an added one must have no effect on the added one.
	@Test
	void addChangesNothingASecondTimeAlsoWhenANewWorkerHasTheSameName() {
		TestWorker added = aWorker("added", "worker 1");
		send(added, added.heartbeat(1));
		assertThat(add(added)).as("the first add").hasStatus2xxSuccessful();
		TestWorker withTheSameName = aWorker("same-name", "worker 1");
		send(withTheSameName, withTheSameName.heartbeat(1));

		assertThat(add(added)).as("the second add").hasStatus2xxSuccessful();

		assertThat(stateOf(added)).as("the state of the added worker").isEqualTo(NOT_REACHABLE);
		assertThat(stateOf(withTheSameName)).as("the state of the worker with the same name").isEqualTo(NEW);
	}

	@Test
	void coreLogsTheUsernameAndTheWorkerNameWhenAnAdminAddsAWorker(CapturedOutput output) {
		LoggedInUser otherAdmin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		String username = LoginRequests.usernameOf(mongo, otherAdmin);
		TestWorker worker = aWorker("worker", "worker 1");
		send(worker, worker.heartbeat(1));

		assertThat(WorkerRequests.add(mvc, otherAdmin.sessionJwt(), worker.id())).as("the add").hasStatus2xxSuccessful();

		assertThat(output.getAll().lines().filter(line -> line.contains(username) && line.contains(worker.name())))
			.as("the log lines with the username and the worker name")
			.singleElement()
			.asString()
			.endsWith(" the worker " + worker.id() + " with the name " + worker.name() + ".");
	}

	/// A heartbeat between the check of the names and the write can bring a name that core did not compare.
	@Test
	void markAddedChangesNothingWhenTheWorkerHasAnotherNameThanTheComparedOne() {
		TestWorker worker = aWorker("worker", "worker 1");
		send(worker, worker.heartbeat(1));

		assertThat(workers.markAdded(worker.id(), prefix + "worker 2", CLOCK.instant())).isFalse();

		assertThat(stateOf(worker)).isEqualTo(NEW);
	}

	/// The add is in the database before the send, so an error would tell the admin that core changed nothing.
	@Test
	void addAddsTheWorkerAndLogsAWarningWhenTheBrokerRefusesThePublicKey(CapturedOutput output) {
		TestWorker worker = aWorker("worker", "worker 1");
		send(worker, worker.heartbeat(1));
		broker.newFullQueueFor(worker.id(), MESSAGES_FOR_A_WORKER);

		assertThat(add(worker)).as("the add").hasStatus2xxSuccessful();

		assertThat(stateOf(worker)).isEqualTo(NOT_REACHABLE);
		assertThat(output.getAll()).contains("Core could not send its public key to a worker");
	}

	private TestWorker aWorker(String directory, String name) {
		return TestWorker.in(tmp.resolve(directory), prefix + name, "1.2.0");
	}

	private MvcTestResult add(TestWorker worker) {
		return WorkerRequests.add(mvc, admin, worker.id());
	}

	private Object stateOf(TestWorker worker) {
		Object state = WorkerRequests.stateOf(mvc, admin, worker.id());
		assertThat(state).as("the state of the worker %s", worker.name()).isNotNull();
		return state;
	}

	private void awaitTheState(TestWorker worker, String state) {
		WorkerRequests.awaitTheState(mvc, admin, worker.id(), state);
	}

	/// Waits until core has the heartbeat. The clock moves before each one, so each one has its own time.
	private void send(TestWorker worker, byte[] heartbeat) {
		CLOCK.advance(A_SECOND);
		connectionOfTheWorkers.sendHeartbeat(heartbeat);
		WorkerRequests.awaitTheHeartbeatAt(mvc, admin, worker.id(), CLOCK.instant());
	}

	private static JsonNode awaitAMessageIn(String queue) {
		List<byte[]> messages = new ArrayList<>();
		await("the message of core for the worker").atMost(LONGEST_WAIT).until(() -> {
			messages.addAll(broker.takeMessages(queue));
			return !messages.isEmpty();
		});
		return JSON.readTree(messages.getFirst());
	}

}
