package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/**
 * The engine of core examines the full workflow of a run before its first request.
 * <ul>
 * <li>A mistake fails the run. The run record names each mistake, 100 or less, and shows {@code not-started} for each node
 * of the workflow, also for a node in a block. The external system gets no request.</li>
 * <li>The run record and the application log hold no value of the workflow.</li>
 * <li>Core confirms the end to the engine when the run record has it, because the engine already saved the job message.</li>
 * </ul>
 * The response to the start shows the run record from before the engine got the run, so each test reads the run record. A
 * save refuses most mistakes, so the tests use an XML body and the method TRACE, which a save accepts, or they change the
 * stored workflow. The clock of the application moves only when a test moves it. The default admin of the setup starts and
 * reads each run, if a test does not say another OpenCelium user.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunPreparationIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final Instant LATEST_START_TIME = Instant.parse("2030-01-02T03:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/** The engine examines a small workflow in some milliseconds. */
	private static final Duration LONGEST_EXAMINATION = Duration.ofSeconds(5);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunPreparationIntegrationTest.class, () -> dataDir);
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

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheFakes() {
		CLOCK.set(START);
		jobMessages.reset();
		external.server().resetRequests();
	}

	/** The run possibly does not reach {@code createCI_1}, because this node is in an IF in the LOOP. */
	@Test
	void readGivesTheFailedRunWithBothErrorsAndNoStartedNodeWhenTheWorkflowHas2Mistakes() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		giveAnXmlBody(workflow, "createCI_1", "<ci/>");
		giveAnXmlBody(workflow, "sendReport_1", "<report/>");

		Map<String, Object> run = readTheFailed(start(make(workflow)));

		assertThat(run).as("the run record").containsEntry("startedAt", null)
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("nodes",
					Map.of("getTickets_1", NOT_STARTED, "loop_1", NOT_STARTED, "if_1", NOT_STARTED, "createCI_1",
							NOT_STARTED, "skipTicket_1", NOT_STARTED, "parallel_1", NOT_STARTED, "notify_1", NOT_STARTED,
							"closeTicket_1", NOT_STARTED, "sendReport_1", NOT_STARTED));
		assertThat(errorsOf(run)).as("the errors")
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple("createCI_1", "/draft/nodes/createCI_1/contentType", "unknown-format"),
					tuple("sendReport_1", "/draft/nodes/sendReport_1/contentType", "unknown-format"));
		assertThat(errorsOf(run)).as("the errors")
			.allSatisfy(error -> assertThat(error).containsOnlyKeys("alias", "path", "code", "message"));
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	@Test
	void readGivesOnlyTheErrorOfTheRequestWhenTheWorkflowHasOperationNodesAndALoopToo() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ObjectNode workflow = WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner));
		((ObjectNode) workflow.at("/draft/nodes/request_1")).put("contentType", "application/xml")
			.withObject("/request")
			.put("body", "<message/>");
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));

		Map<String, Object> run = readTheFailed(start(key));

		assertThat(errorsOf(run)).as("the errors")
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple("request_1", "/draft/nodes/request_1/contentType", "unknown-format"));
		assertThat(run).as("the run record")
			.containsEntry("nodes",
					Map.of("getTickets_1", NOT_STARTED, "loop_1", NOT_STARTED, "if_1", NOT_STARTED, "createCI_1",
							NOT_STARTED, "parallel_1", NOT_STARTED, "updateTicket_1", NOT_STARTED, "request_1",
							NOT_STARTED));
	}

	/** A run that did not fail before this time gets the error {@code start-too-late}. */
	@Test
	void readKeepsTheFailedRunWhenItsLatestStartTimeIsOver() {
		ObjectNode workflow = WorkflowFixture.withASequence();
		giveAnXmlBody(workflow, "createCI_1", "<ci/>");
		String run = start(make(workflow));
		Map<String, Object> failed = readTheFailed(run);

		CLOCK.set(LATEST_START_TIME);

		assertThat(read(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run)).isEqualTo(failed);
	}

	/** The equals sign is at the index 24. A save refuses this condition, so the test changes the stored workflow. */
	@Test
	void readGivesTheCodeAndThePositionOfTheSaveWhenTheStoredConditionIsIncorrect() {
		String key = make(WorkflowFixture.withNode("if_1", """
				{ "type": "if", "condition": "{#webhook.body.$.limit} == 5" }
				"""));
		StoredWorkflows.setField(mongo, key, "nodes.if_1.condition", "{#webhook.body.$.limit} = 5");

		Map<String, Object> run = readTheFailed(start(key));

		assertThat(errorsOf(run)).as("the errors")
			.singleElement()
			.satisfies(error -> assertThat(error).containsOnlyKeys("alias", "path", "code", "position", "message")
				.containsEntry("alias", "if_1")
				.containsEntry("path", "/draft/nodes/if_1/condition")
				.containsEntry("code", "invalid-expression")
				.containsEntry("position", 24));
		assertThat(run).as("the run record").containsEntry("nodes", Map.of("if_1", NOT_STARTED));
	}

	@Test
	void readGives100ErrorsAndEachNodeWhenTheWorkflowHas101Mistakes() {
		String incorrect = """
				{ "type": "request", "method": "TRACE", "url": "https://api.example.com/tickets" }
				""";
		Map<String, String> requests = IntStream.range(0, 101)
			.boxed()
			.collect(Collectors.toMap(i -> "request_" + i, _ -> incorrect));

		Map<String, Object> run = readTheFailed(start(make(WorkflowFixture.withNodes(requests))));

		assertThat(errorsOf(run)).as("the errors")
			.hasSize(100)
			.allSatisfy(error -> assertThat(error)
				.containsEntry("path", "/draft/nodes/" + error.get("alias") + "/method")
				.containsEntry("code", "incorrect-value"));
		assertThat((Map<?, ?>) run.get("nodes")).as("the nodes").hasSize(101).allSatisfy((_, node) -> assertThat(node)
			.isEqualTo(NOT_STARTED));
	}

	/** Each of the 3 nodes has a mistake, and a value with the text in another place: the URL, a header and the body. */
	@Test
	void theRunRecordAndTheLogHoldNoValueOfTheWorkflowWhenTheRunFails(CapturedOutput output) {
		String hidden = "hidden" + UUID.randomUUID();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "TRACE", "url": "https://api.example.com/tickets?key=HIDDEN" }
				""");
		nodes.put("createCI_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/objects",
				  "request": { "header": { "X-Api-Key": "HIDDEN €" } } }
				""");
		nodes.put("sendReport_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/reports",
				  "contentType": "application/xml", "request": { "body": "<key>HIDDEN</key>" } }
				""");
		nodes.replaceAll((_, node) -> node.replace("HIDDEN", hidden));

		String run = start(make(WorkflowFixture.withNodes(nodes)));
		Map<String, Object> failed = readTheFailed(run);

		assertThat(errorsOf(failed)).as("the errors")
			.extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple("/draft/nodes/getTickets_1/method", "incorrect-value"),
					tuple("/draft/nodes/createCI_1/request/header/X-Api-Key", "incorrect-value"),
					tuple("/draft/nodes/sendReport_1/contentType", "unknown-format"));
		assertThat(failed.toString()).as("the run record").doesNotContain(hidden);
		assertThat(output.getAll()).as("the application log").doesNotContain(hidden);
	}

	@Test
	void coreConfirmsTheEndAfterTheRunRecordHasItWhenTheRunEndsBeforeItsFlowStarts() {
		ObjectNode workflow = WorkflowFixture.withASequence();
		giveAnXmlBody(workflow, "createCI_1", "<ci/>");
		String key = make(workflow);
		Map<String, List<Object>> statesAtTheConfirmation = jobMessages.readAtEachConfirmation(
				confirmed -> RunRequests.readAsTheDefaultAdmin(mvc, confirmed).get("state"));

		String run = start(key);

		assertThat(readTheFailed(run)).as("the run record").containsEntry("startedAt", null);
		await().atMost(LONGEST_EXAMINATION)
			.untilAsserted(() -> assertThat(statesAtTheConfirmation.getOrDefault(run, List.of()))
				.as("the state in the run record at the confirmation")
				.containsOnly("failed"));
	}

	private static void giveAnXmlBody(ObjectNode workflow, String alias, String body) {
		ObjectNode node = (ObjectNode) workflow.at("/draft/nodes/" + alias);
		node.put("contentType", "application/xml").putObject("request").put("body", body);
	}

	/**
	 * Makes the workflow for the default admin with a workflow name of its own, and gives its key. Each URL with the host
	 * {@code api.example.com} gets the address of the external system.
	 */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	/** Starts the workflow, whose run waits at first, and gives the run ID. */
	private String start(String key) {
		MvcTestResult start = RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);
		RunAssertions.assertWaiting(start);
		return RunRequests.runOf(start);
	}

	/** The fields of the run record of the default admin after the run failed. Each of its errors has a message. */
	private Map<String, Object> readTheFailed(String run) {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		await().atMost(LONGEST_EXAMINATION)
			.untilAsserted(() -> assertThat(read(sessionJwt, run)).as("the run record").containsEntry("state", "failed"));
		Map<String, Object> failed = read(sessionJwt, run);
		assertThat(errorsOf(failed)).as("the errors")
			.allSatisfy(error -> assertThat((String) error.get("message")).as("the message").isNotBlank());
		return failed;
	}

	/** The fields of the run record, which core must find. */
	private Map<String, Object> read(String sessionJwt, String run) {
		MvcTestResult read = RunRequests.read(mvc, sessionJwt, run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
