package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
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
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Core gives a job message to its own engine only while the setting {@code broker.host} has no value. With a value, a run
 * waits without a turn, and the engine of core gets nothing. A change of the setting applies to each later turn, also of a
 * run that waits already, without a restart of core. A run that had its turn before the change stays in core.
 * <p>
 * With the choice {@code wait} for the second start, a run also waits for the open run of its workflow. With a broker host,
 * it still shows the reason of the broker.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunTransportIntegrationTest {

	private static final String BROKER_HOST = "broker.host";

	private static final String A_BROKER = "\"rabbit.internal\"";

	/** In this time, core would give a turn that it must not give. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	/** In this time, core examines its run queue again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunTransportIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	RecordedJobMessages jobMessages;

	@BeforeEach
	void removeTheWaitingRunsTheSettingsAndTheJobMessagesOfAnotherTest() {
		// The runs first: without the broker host, they would get a turn.
		StoredRuns.removeEachWithoutATurn(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
		// The engine cannot open these bytes, and they name no run. So each run waits, and it sends no request.
		jobMessages.changeEach(_ -> new byte[0]);
	}

	@Test
	void startGivesARunThatWaitsAndTheEngineGetsNothingWhenTheSettingsHaveABrokerHost() {
		String workflow = makeAWorkflow();
		SettingsRequests.set(mvc, BROKER_HOST, A_BROKER);

		String run = RunRequests.runOf(start(workflow));

		assertWaitsForTheBroker(run);
	}

	/** The port keeps its value: only the host decides if there is a broker connection. */
	@Test
	void theWaitingRunGetsItsTurnWhenAnAdminRemovesTheBrokerHost() {
		String workflow = makeAWorkflow();
		SettingsRequests.set(mvc, BROKER_HOST, A_BROKER);
		SettingsRequests.set(mvc, "broker.port", "5673");
		String run = RunRequests.runOf(start(workflow));
		assertWaitsForTheBroker(run);

		SettingsRequests.set(mvc, BROKER_HOST, "null");

		jobMessages.awaitTheOneOf(run);
		assertThat(read(run)).as("the run after its turn").containsEntry("waitReason", null);
	}

	/** The engine of core has the earlier run, so the broker is no reason for its wait. */
	@Test
	void readGivesAReasonOnlyForTheLaterRunWhenAnAdminSetsTheBrokerHostAfterTheTurnOfTheEarlierOne() {
		String workflow = makeAWorkflow();
		String earlier = RunRequests.runOf(start(workflow));
		jobMessages.awaitTheOneOf(earlier);

		SettingsRequests.set(mvc, BROKER_HOST, A_BROKER);
		String later = RunRequests.runOf(start(workflow));

		assertWaitsForTheBroker(later);
		assertThat(read(earlier)).as("the earlier run").containsEntry("state", "waiting").containsEntry("waitReason", null);
	}

	/** The run waits without a turn while the admin sets the broker host. */
	@Test
	void theWaitingRunGetsNoTurnWhenAnAdminSetsTheBrokerHostDuringTheWait() {
		String workflow = makeAWorkflow();
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = RunRequests.runOf(start(workflow));

		SettingsRequests.set(mvc, BROKER_HOST, A_BROKER);
		jobMessages.letGo();

		assertWaitsForTheBroker(run);
	}

	/** The engine of core has the open run, so only the next run shows a reason. */
	@Test
	void readGivesBrokerNotReachableWhenTheRunAlsoWaitsForTheOpenRunOfItsWorkflow() {
		String workflow = makeAWorkflowWithWait();
		String open = RunRequests.runOf(start(workflow));
		jobMessages.awaitTheOneOf(open);

		SettingsRequests.set(mvc, BROKER_HOST, A_BROKER);
		String next = RunRequests.runOf(start(workflow));

		assertWaitsForTheBroker(next);
		assertThat(read(open)).as("the open run").containsEntry("state", "waiting").containsEntry("waitReason", null);
	}

	private String makeAWorkflowWithWait() {
		ObjectNode workflow = WorkflowFixture.withoutARequest().put("name", "Count " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", "wait");
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow.toString()));
	}

	/** Makes a workflow with 1 raw request and with a workflow name of its own, and gives its key. */
	private String makeAWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				WorkflowFixture.withRequestBody("Sync " + UUID.randomUUID(), "{ \"text\": \"New ticket\" }")));
	}

	private MvcTestResult start(String workflow) {
		return RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
	}

	/** Core reads the workflow at the turn, so a run without a turn has no revision number. */
	private void assertWaitsForTheBroker(String run) {
		await().during(TIME_OF_A_WRONG_TURN).atMost(LONGEST_WAIT).untilAsserted(() -> {
			Map<String, Object> waiting = read(run);
			assertThat(waiting).as("the run without a turn")
				.containsEntry("state", "waiting")
				.containsEntry("waitReason", "broker-not-reachable");
			assertThat(((Map<?, ?>) waiting.get("workflow")).get("revision")).as("the revision number").isNull();
		});
		assertThat(jobMessages.numberOf(run)).as("the job messages that the engine of core gets").isZero();
	}

	/** The fields of the run record, which core must find. */
	private Map<String, Object> read(String run) {
		MvcTestResult read = RunRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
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
