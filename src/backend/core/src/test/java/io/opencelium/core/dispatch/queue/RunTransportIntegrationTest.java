package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.json.JSONException;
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
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Core gives a job message to its own engine only while the setting {@code broker.host} has no value. With a value at the
 * turn of a run, the run fails with {@code transport-not-available}, and the engine of core gets nothing. A change of the
 * setting applies to each later turn, also of a run that waits already, without a restart of core.
 * <p>
 * The broker host does not change the choice for the second start: with {@code wait}, a run waits for the open run of its
 * workflow also then.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunTransportIntegrationTest {

	private static final String BROKER_HOST = "broker.host";

	private static final String TRANSPORT_NOT_AVAILABLE = """
			[ { "code": "transport-not-available" } ]
			""";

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
	void removeTheSettingsAndTheJobMessagesOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
		// The engine cannot open these bytes, and they name no run. So each run waits, and it sends no request.
		jobMessages.changeEach(_ -> new byte[0]);
	}

	@Test
	void startGivesAFailedRunAndTheEngineGetsNothingWhenTheSettingsHaveABrokerHost() throws JSONException {
		String workflow = makeAWorkflow();
		SettingsRequests.set(mvc, BROKER_HOST, "\"rabbit.internal\"");

		Map<String, Object> failed = startAndAwaitTheEnd(workflow);

		RunAssertions.assertFailed(failed, TRANSPORT_NOT_AVAILABLE);
		assertThat((String) RunAssertions.errorsOfAFailed(failed).getFirst().get("message")).as("the message")
			.doesNotContain("rabbit.internal");
		assertThat(jobMessages.all()).as("the job messages that the engine of core gets").isEmpty();
	}

	/** The port keeps its value: only the host decides if there is a broker connection. */
	@Test
	void startGivesAWaitingRunWhenAnAdminRemovesTheBrokerHost() throws JSONException {
		String workflow = makeAWorkflow();
		SettingsRequests.set(mvc, BROKER_HOST, "\"rabbit.internal\"");
		SettingsRequests.set(mvc, "broker.port", "5673");
		RunAssertions.assertFailed(startAndAwaitTheEnd(workflow), TRANSPORT_NOT_AVAILABLE);

		SettingsRequests.set(mvc, BROKER_HOST, "null");

		RunAssertions.assertWaiting(start(workflow));
		assertThat(jobMessages.single()).as("the job message that the engine of core gets").isNotEmpty();
	}

	@Test
	void readGivesTheWaitingRunWhenAnAdminSetsTheBrokerHostAfterItsTurn() throws JSONException {
		String workflow = makeAWorkflow();
		MvcTestResult earlier = start(workflow);
		RunAssertions.assertWaiting(earlier);
		jobMessages.awaitTheOneOf(RunRequests.runOf(earlier));

		SettingsRequests.set(mvc, BROKER_HOST, "\"rabbit.internal\"");

		RunAssertions.assertFailed(startAndAwaitTheEnd(workflow), TRANSPORT_NOT_AVAILABLE);
		assertThat(read(RunRequests.runOf(earlier))).as("the earlier run").containsEntry("state", "waiting");
	}

	/** The run waits without a turn while the admin sets the broker host. */
	@Test
	void readGivesTransportNotAvailableWhenAnAdminSetsTheBrokerHostDuringTheWait() throws JSONException {
		String workflow = makeAWorkflow();
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = RunRequests.runOf(start(workflow));

		SettingsRequests.set(mvc, BROKER_HOST, "\"rabbit.internal\"");
		jobMessages.letGo();

		RunAssertions.assertFailed(RunRequests.awaitTheEnd(mvc, run), TRANSPORT_NOT_AVAILABLE);
		assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isZero();
	}

	/** The failed run of another workflow is the later one, so core looked at the waiting run before it. */
	@Test
	void readGivesTheWaitingRunWhenAnAdminSetsTheBrokerHostDuringTheOpenRunOfAWorkflowWithWait() throws JSONException {
		String workflow = makeAWorkflowWithWait();
		String open = RunRequests.runOf(start(workflow));
		jobMessages.awaitTheOneOf(open);

		SettingsRequests.set(mvc, BROKER_HOST, "\"rabbit.internal\"");
		String next = RunRequests.runOf(start(workflow));

		RunAssertions.assertFailed(startAndAwaitTheEnd(makeAWorkflow()), TRANSPORT_NOT_AVAILABLE);
		assertThat(read(next)).as("the next run of the workflow with the open run").containsEntry("state", "waiting");
		assertThat(jobMessages.runs()).as("the runs with a job message").containsExactly(open);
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

	private Map<String, Object> startAndAwaitTheEnd(String workflow) {
		return RunRequests.startAndAwaitTheEnd(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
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
