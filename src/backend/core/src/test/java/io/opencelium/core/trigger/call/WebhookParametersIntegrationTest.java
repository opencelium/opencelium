package io.opencelium.core.trigger.call;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredStartData;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;

import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
class WebhookParametersIntegrationTest {

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String LINK_ONLY = "link-only";

	private static final String PARALLEL = "parallel";

	private static final String JSON = "application/json";

	private static final String THE_TICKET_ID = """
			[ { "in": "body", "path": "$.ticket.id", "type": "number", "required": true } ]""";

	private static final String THE_COUNT = """
			[ { "in": "query", "path": "$.count", "type": "number", "required": true } ]""";

	private static final String CORRECT_BODY = "{ \"ticket\": { \"id\": 4711 } }";

	private static final String INCORRECT_BODY = "{ \"ticket\": {} }";

	private static final int ONE_MEGABYTE = 1_048_576;

	private static final String WEBHOOKS = "webhooks";

	/// A webhook that core kept before a webhook had expected parameters.
	private static final Set<String> FIELDS_WITHOUT_THE_PARAMETERS = Set.of("_id", "_class", "tenantId", "workflowKey",
			"name", "enabled", "callForm", "accessKeyHash");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookParametersIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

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

	@Autowired
	EngineKeys engineKeys;

	private LoggedInUser owner;

	@BeforeEach
	void useTheDefaultSettings() {
		mongo.getCollection("settings").deleteMany(new Document());
		StoredStartData.removeEach(mongo);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@AfterEach
	void letTheHeldTurnsGo() {
		StoredRuns.removeEachWithoutATurn(mongo);
		jobMessages.reset();
	}

	@Test
	void theMakeAndTheReadShowTheParametersWhenAWebhookHasThem() {
		MvcTestResult make = WebhookRequests.make(mvc, owner.sessionJwt(),
				WebhookRequests.makeBodyWithParameters(aWorkflowWith(PARALLEL), "Ticket system", LINK_AND_KEY, """
						[ { "in": "body", "path": "$.ticket.id", "type": "number", "required": true },
						  { "in": "body", "path": "$.ticket.labels", "type": "array", "required": false },
						  { "in": "query", "path": "$.host", "type": "text" } ]"""));

		List<Map<String, Object>> parameters = List.of(
				Map.of("in", "body", "path", "$.ticket.id", "type", "number", "required", true),
				Map.of("in", "body", "path", "$.ticket.labels", "type", "array", "required", false),
				Map.of("in", "query", "path", "$.host", "type", "text", "required", false));
		String key = WebhookRequests.keyOf(make);
		assertThat(WebhookRequests.withoutTheAccessKey(make)).as("the make").containsEntry("parameters", parameters);
		assertThat(WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), key))).as("the read")
			.containsEntry("parameters", parameters);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			application/json | { "ticket": { "title": "Printer" } }
			application/json | { "ticket": { "id": "Printer" } }
			application/json | { "ticket": { "id": null } }
			application/json | { "title": "Printer" }
			application/json | ''
			text/plain       | { "ticket": { "id": 4711 } }
			""")
	void callStartsNoRunAndNamesTheParameterWhenTheBodyDoesNotHaveItWithItsType(String mediaType, String body)
			throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, THE_TICKET_ID);
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = callWithTheHeader(webhook, mediaType, body);

		assertThat(WebhookCalls.incorrectParametersOf(call)).containsExactly("body.$.ticket.id");
		assertStartedNoRun(before);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { CORRECT_BODY,
			"{ \"ticket\": { \"id\": 4711, \"title\": \"Printer\" }, \"sender\": [ \"a\" ] }" })
	void callStartsARunWhenTheBodyHasTheParameterWithItsType(String body) throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, THE_TICKET_ID);

		String run = WebhookCalls.runOf(callWithTheHeader(webhook, JSON, body));

		assertThat(startDataInTheJobMessageOf(run).body()).as("the body in the job message").isEqualTo(body);
		assertCompletes(run);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "?host=srv1", "?count=five", "?count=", "?count=5&count=6" })
	void callStartsNoRunAndNamesTheParameterWhenTheQueryDoesNotHaveIt1TimeWithItsType(String query) throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, THE_COUNT);
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().send("GET", webhook.link() + query, Map.of(), "");

		assertThat(WebhookCalls.incorrectParametersOf(call)).containsExactly("query.$.count");
		assertStartedNoRun(before);
	}

	@Test
	void callStartsARunWithTheTextOfTheQueryWhenItAgreesWithTheTypeOfTheParameter() throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, """
				[ { "in": "query", "path": "$.count", "type": "number", "required": true },
				  { "in": "query", "path": "$.urgent", "type": "boolean", "required": true } ]""");

		String run = WebhookCalls
			.runOf(calls().send("GET", webhook.link() + "?count=5&host=srv1&urgent=true", Map.of(), ""));

		assertThat(startDataInTheJobMessageOf(run).query()).as("the query in the job message")
			.isEqualTo(Map.of("count", List.of("5"), "host", List.of("srv1"), "urgent", List.of("true")));
		assertCompletes(run);
	}

	/// A read of the parameters by Tomcat mixes the form with the query.
	@Test
	void callStartsNoRunWhenOnlyTheFormInTheBodyHasTheParameterOfTheQuery() throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, THE_COUNT);
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = callWithTheHeader(webhook, "application/x-www-form-urlencoded", "count=5");

		assertThat(WebhookCalls.incorrectParametersOf(call)).containsExactly("query.$.count");
		assertStartedNoRun(before);
	}

	@Test
	void callNamesEachIncorrectParameterAndNoCorrectOneWhenTheCallHasBoth() throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, """
				[ { "in": "body", "path": "$.ticket.id", "type": "number", "required": true },
				  { "in": "body", "path": "$.ticket.title", "type": "text", "required": true },
				  { "in": "body", "path": "$.ticket.urgent", "type": "boolean" },
				  { "in": "query", "path": "$.host", "type": "text", "required": true },
				  { "in": "query", "path": "$.count", "type": "number", "required": true } ]""");

		HttpResponse<String> call = calls().send("POST", webhook.link() + "?host=srv1", Map.of("Content-Type", JSON),
				"{ \"ticket\": { \"id\": 4711, \"urgent\": \"yes\" } }");

		assertThat(WebhookCalls.errorsOf(call)).containsExactlyInAnyOrder(
				Map.of("field", "body.$.ticket.title", "problem", "missing-field"),
				Map.of("field", "body.$.ticket.urgent", "problem", "wrong-type"),
				Map.of("field", "query.$.count", "problem", "missing-field"));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			application/json | { "ticket": {} }
			application/json | { "ticket": { "id": null } }
			application/json | ''
			text/plain       | New ticket
			""")
	void callStartsARunWhenTheCallDoesNotHaveAParameterThatIsNotRequired(String mediaType, String body)
			throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, """
				[ { "in": "body", "path": "$.ticket.id", "type": "number" },
				  { "in": "query", "path": "$.count", "type": "number", "required": false } ]""");

		assertCompletes(WebhookCalls.runOf(callWithTheHeader(webhook, mediaType, body)));
	}

	@Test
	void theResponseAndTheLogHaveNoValueOfTheCallWhenAParameterIsIncorrect(CapturedOutput output) throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, """
				[ { "in": "body", "path": "$.ticket.id", "type": "number", "required": true },
				  { "in": "query", "path": "$.count", "type": "number", "required": true } ]""");

		HttpResponse<String> call = calls().send("POST", webhook.link() + "?count=value-of-the-query",
				Map.of("Content-Type", JSON), "{ \"ticket\": { \"id\": \"value-of-the-body\" } }");

		assertThat(WebhookCalls.incorrectParametersOf(call)).hasSize(2);
		WebhookCalls.assertShowsNoAccessKey(call, webhook);
		assertThat(call.body()).doesNotContain("value-of-the-query", "value-of-the-body", "instance", webhook.key());
		assertThat(output.getAll()).doesNotContain("value-of-the-query", "value-of-the-body");
	}

	/// The parameters must tell nothing to a caller without the access key.
	@Test
	void callGives404AndNot400WhenTheAccessKeyAndAParameterAreIncorrect() throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, THE_TICKET_ID);
		Webhook withoutItsAccessKey = new Webhook(webhook.key(), UUID.randomUUID().toString());

		WebhookCalls.assertProblem(callWithTheHeader(withoutItsAccessKey, JSON, INCORRECT_BODY), 404,
				"webhook-not-found");
	}

	@Test
	void callGives413AndNot400WhenTheBodyIsTooLargeAndDoesNotHaveTheParameter() throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, THE_TICKET_ID);

		WebhookCalls.assertProblem(callWithTheHeader(webhook, "text/plain", "x".repeat(ONE_MEGABYTE + 1)), 413,
				"body-too-large");
	}

	@Test
	void callGives400AndNot409WhenAParameterIsIncorrectAndTheWorkflowWithSkipHasAWaitingRun() throws Exception {
		Webhook webhook = aWebhook("skip", LINK_AND_KEY, THE_TICKET_ID);
		RunRequests.holdTheTurns(mvc, jobMessages);
		WebhookCalls.runOf(callWithTheHeader(webhook, JSON, CORRECT_BODY));

		HttpResponse<String> incorrect = callWithTheHeader(webhook, JSON, INCORRECT_BODY);
		HttpResponse<String> correct = callWithTheHeader(webhook, JSON, CORRECT_BODY);

		assertThat(WebhookCalls.incorrectParametersOf(incorrect)).containsExactly("body.$.ticket.id");
		WebhookCalls.assertProblem(correct, 409, "run-skipped");
	}

	@Test
	void callGives400AndNot429WhenAParameterIsIncorrectAndTheRunQueueIsFull() throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, THE_TICKET_ID);
		RunRequests.holdTheTurns(mvc, jobMessages);
		SettingsRequests.set(mvc, "runs.max-waiting", "1");
		WebhookCalls.runOf(callWithTheHeader(webhook, JSON, CORRECT_BODY));

		HttpResponse<String> incorrect = callWithTheHeader(webhook, JSON, INCORRECT_BODY);
		HttpResponse<String> correct = callWithTheHeader(webhook, JSON, CORRECT_BODY);

		assertThat(WebhookCalls.incorrectParametersOf(incorrect)).containsExactly("body.$.ticket.id");
		WebhookCalls.assertProblem(correct, 429, "too-many-waiting");
	}

	@Test
	void theReadShowsNoParameterAndACallStartsARunWhenTheStoredWebhookHasNoFieldForThem() throws Exception {
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowWith(PARALLEL), LINK_AND_KEY);
		Document id = new Document("_id", webhook.key());
		Document stored = mongo.getCollection(WEBHOOKS).find(id).first();
		assertThat(stored).as("the stored webhook").isNotNull();
		stored.keySet().retainAll(FIELDS_WITHOUT_THE_PARAMETERS);
		mongo.getCollection(WEBHOOKS).replaceOne(id, stored);

		String run = WebhookCalls.runOf(callWithTheHeader(webhook, JSON, INCORRECT_BODY));

		assertCompletes(run);
		assertThat(WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), webhook.key())))
			.as("the read").containsEntry("parameters", List.of());
	}

	private void assertStartedNoRun(long runsBefore) {
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").isEmpty();
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("errors", List.of())
			.containsEntry("state", "completed");
	}

	private RunStartData startDataInTheJobMessageOf(String run) {
		RunStartData startData = new JobMessageOpen(engineKeys).open(jobMessages.awaitTheOneOf(run))
			.orElseThrow()
			.message()
			.startData();
		assertThat(startData).as("the start data in the job message").isNotNull();
		return startData;
	}

	private HttpResponse<String> callWithTheHeader(Webhook webhook, String mediaType, String body) throws Exception {
		return calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type", mediaType), body);
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(String callForm, String parameters) {
		return aWebhook(PARALLEL, callForm, parameters);
	}

	private Webhook aWebhook(String secondStart, String callForm, String parameters) {
		return WebhookCalls.makeWithParameters(mvc, owner.sessionJwt(), aWorkflowWith(secondStart), callForm, parameters);
	}

	private String aWorkflowWith(String secondStart) {
		ObjectNode workflow = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", secondStart);
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
