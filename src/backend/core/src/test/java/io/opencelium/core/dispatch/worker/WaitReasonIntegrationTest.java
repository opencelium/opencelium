package io.opencelium.core.dispatch.worker;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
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
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fake.BrokerRelay;
import io.opencelium.execution.transport.amqp.AmqpConnection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// With a broker in the settings, a run waits while no worker can take it, and its run record shows the reason of this
/// moment to each OpenCelium user who can read it. Core connects through a relay, so a test takes the connection away.
@MongoIntegrationTest
@AutoConfigureMockMvc
class WaitReasonIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final String BROKER_NOT_REACHABLE = "broker-not-reachable";

	private static final String NO_WORKER = "no-worker";

	private static final String NO_FREE_PLACE = "no-free-place";

	/// In this time, core would give a turn that it must not give.
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static AmqpConnection connectionOfTheWorkers;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WaitReasonIntegrationTest.class, () -> dataDir);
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

	@Autowired
	RecordedJobMessages jobMessages;

	@TempDir
	Path tmp;

	private BrokerRelay relay;

	private String admin;

	/// A member, who cannot read the worker list.
	private LoggedInUser owner;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(WaitReasonIntegrationTest.class);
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
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/// The runs first: without a broker, they would get a turn.
	@AfterEach
	void removeTheWaitingRunsAndTheBroker() {
		StoredRuns.removeEachWithoutATurn(mongo);
		jobMessages.reset();
		BrokerOfCore.remove(mvc, admin);
		relay.close();
	}

	@Test
	void startAndReadGiveBrokerNotReachableWhenCoreHasNoConnectionToRabbitMq() {
		relay.cut();
		setTheBroker();

		MvcTestResult start = start(aWorkflow());

		assertThat(WorkflowRequests.fieldsOf(start)).as("the run record in the response of the start")
			.containsEntry("state", "waiting")
			.containsEntry("waitReason", BROKER_NOT_REACHABLE);
		assertWaits(RunRequests.runOf(start), BROKER_NOT_REACHABLE);
	}

	@Test
	void readGivesNoWorkerWhenTheListIsEmptyOrEachWorkerIsNewOrNotReachable() {
		connectCore();
		String run = RunRequests.runOf(start(aWorkflow()));
		assertWaits(run, NO_WORKER);

		TestWorker added = aWorker("worker-1");
		added.becomeOnline(mvc, admin, broker, connectionOfTheWorkers);
		CLOCK.advance(Duration.ofSeconds(31));
		TestWorker withoutAnAdd = aWorker("worker-2");
		connectionOfTheWorkers.sendHeartbeat(withoutAnAdd.heartbeat(1));
		WorkerRequests.awaitTheState(mvc, admin, withoutAnAdd.id(), WorkerRequests.NEW);
		assertThat(WorkerRequests.stateOf(mvc, admin, added.id())).as("the state of the added worker")
			.isEqualTo(WorkerRequests.NOT_REACHABLE);

		assertWaits(run, NO_WORKER);
	}

	/// The names of the infrastructure are only for an installation admin.
	@Test
	void readGivesNoFreePlaceWithoutANameOfTheWorkerOrOfTheBrokerWhenAWorkerIsOnline() {
		connectCore();
		TestWorker worker = aWorker("srv-7.internal");
		worker.becomeOnline(mvc, admin, broker, connectionOfTheWorkers);

		String run = RunRequests.runOf(start(aWorkflow()));

		assertWaits(run, NO_FREE_PLACE);
		assertThat(LoginRequests.bodyOf(read(run))).as("the run record")
			.doesNotContain(worker.name(), worker.id(), relay.host(), broker.virtualHost(), user.name());
	}

	/// The worker stays `online` after the loss of the connection, so 2 reasons apply then, and the first one counts.
	@Test
	void readGivesEachNextReasonAndTheStoredRunStaysTheSameWhenTheBrokerAndTheWorkersChange() {
		relay.cut();
		setTheBroker();
		String run = RunRequests.runOf(start(aWorkflow()));
		Document stored = StoredRuns.find(mongo, run);
		assertWaits(run, BROKER_NOT_REACHABLE);

		relay.restore();
		BrokerOfCore.awaitTheState(mvc, admin, BrokerOfCore.CONNECTED);
		assertWaits(run, NO_WORKER);

		TestWorker worker = aWorker("worker-1");
		worker.becomeOnline(mvc, admin, broker, connectionOfTheWorkers);
		assertWaits(run, NO_FREE_PLACE);

		relay.cut();
		BrokerOfCore.awaitTheState(mvc, admin, BrokerOfCore.NOT_REACHABLE);
		assertThat(WorkerRequests.stateOf(mvc, admin, worker.id())).as("the state of the worker")
			.isEqualTo(WorkerRequests.ONLINE);
		assertWaits(run, BROKER_NOT_REACHABLE);
		assertThat(StoredRuns.find(mongo, run)).as("the stored run after each reason").isEqualTo(stored);
	}

	@Test
	void readGivesTheCompletedRunWithoutAReasonWhenAnAdminRemovesTheBroker() {
		connectCore();
		String run = RunRequests.runOf(start(aWorkflow()));
		assertWaits(run, NO_WORKER);

		BrokerOfCore.remove(mvc, admin);

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run after the remove of the broker")
			.containsEntry("state", "completed")
			.containsEntry("waitReason", null);
	}

	@Test
	void readGivesTheStoppedRunWithoutAReasonWhenTheOwnerStopsTheWaitingRun() {
		connectCore();
		String run = RunRequests.runOf(start(aWorkflow()));
		assertWaits(run, NO_WORKER);

		assertThat(RunRequests.stop(mvc, owner.sessionJwt(), run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);

		assertThat(fieldsOf(run)).as("the run after the stop")
			.containsEntry("state", "stopped")
			.containsEntry("waitReason", null);
	}

	/// The transport holds the job message of the first run, so this run uses the only place of core.
	@Test
	void readGivesNoReasonWhenTheSettingsHaveNoBrokerAndARunWaitsForCoreOrForItsWorkflow() {
		SettingsRequests.set(mvc, "runs.max-parallel", "1");
		jobMessages.hold();
		String workflow = make(withWait(WorkflowFixture.withoutARequest()));
		String atItsTurn = RunRequests.runOf(start(workflow));
		await("the held job message").atMost(LONGEST_WAIT).until(() -> jobMessages.held() == 1);

		String forItsWorkflow = RunRequests.runOf(start(workflow));
		String forAPlaceOfCore = RunRequests.runOf(start(aWorkflow()));

		assertThat(List.of(atItsTurn, forItsWorkflow, forAPlaceOfCore)).allSatisfy(run -> assertWaits(run, null));
	}

	private void setTheBroker() {
		BrokerOfCore.set(mvc, admin, broker, relay.host(), relay.port(), user);
	}

	private void connectCore() {
		setTheBroker();
		BrokerOfCore.awaitTheState(mvc, admin, BrokerOfCore.CONNECTED);
	}

	private TestWorker aWorker(String name) {
		return TestWorker.in(tmp.resolve(name), name, "1.2.0");
	}

	private void assertWaits(String run, @Nullable String waitReason) {
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(fieldsOf(run)).as("the waiting run")
				.containsEntry("state", "waiting")
				.containsEntry("waitReason", waitReason));
	}

	private Map<String, Object> fieldsOf(String run) {
		return WorkflowRequests.fieldsOf(read(run));
	}

	private MvcTestResult read(String run) {
		MvcTestResult read = RunRequests.read(mvc, owner.sessionJwt(), run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return read;
	}

	private MvcTestResult start(String workflow) {
		return RunRequests.start(mvc, owner.sessionJwt(), workflow);
	}

	private String aWorkflow() {
		return make(WorkflowFixture.withoutARequest());
	}

	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Count " + UUID.randomUUID()).toString()));
	}

	private static ObjectNode withWait(ObjectNode workflow) {
		workflow.putObject("settings").put("secondStart", "wait");
		return workflow;
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
