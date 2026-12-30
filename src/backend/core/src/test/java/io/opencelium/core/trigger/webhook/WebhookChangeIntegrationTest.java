package io.opencelium.core.trigger.webhook;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(StepBeforeTheBody.class)
class WebhookChangeIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String LINK_ONLY = "link-only";

	private static final String THE_TICKET_ID = """
			[ { "in": "body", "path": "$.ticket.id", "type": "number", "required": true } ]""";

	private static final String THE_HOST = """
			[ { "in": "query", "path": "$.host", "type": "text", "required": true } ]""";

	private static final String UNKNOWN_KEY = "7c20e1";

	private static final String TO_SHOP = "{\"name\": \"Shop\"}";

	private static final int LIMIT_BYTES = 65_536;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookChangeIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@MockitoSpyBean
	WorkflowsForTriggers workflows;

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
	StepBeforeTheBody body;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
	}

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@Test
	void changeKeepsTheAccessKeyWhenItChangesTheCallForm2Times() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, LINK_AND_KEY);

		assertThat(change(owner, webhook, "{\"callForm\": \"link-only\"}")).as("the first change").hasStatusOk();
		WebhookCalls.assertStartedARun(mvc, calls().withTheLink("GET", webhook));

		assertThat(change(owner, webhook, "{\"callForm\": \"link-and-key\"}")).as("the second change").hasStatusOk();
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(webhook));
		WebhookCalls.assertNotFound(calls().withTheLink("GET", webhook));
	}

	@Test
	void changeSwitchesTheWebhookOffAndOnWhenTheBodyHasEnabled() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, LINK_AND_KEY);

		assertThat(change(owner, webhook, "{\"enabled\": false}")).as("the switch-off").hasStatusOk();
		WebhookCalls.assertNotFound(calls().withTheHeader(webhook));

		assertThat(change(owner, webhook, "{\"enabled\": true}")).as("the switch-on").hasStatusOk();
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(webhook));
	}

	/// Core compares the access key before it reads the body, so the switch-off comes after that comparison.
	@Test
	void callGives404AndStartsNoRunWhenTheWebhookIsSwitchedOffBeforeTheBodyOfTheCall() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, LINK_AND_KEY);
		long before = StoredRuns.count(mongo);
		AtomicReference<MvcTestResult> switchOff = new AtomicReference<>();
		body.set(() -> switchOff.set(change(owner, webhook, "{\"enabled\": false}")));

		HttpResponse<String> call = calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey()), "ticket 4711");

		assertThat(switchOff.get()).as("the switch-off before the body").isNotNull().hasStatusOk();
		WebhookCalls.assertNotFound(call);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("changesOf1Field")
	void changeGivesTheReadFormAndChangesOnlyTheFieldOfItsBodyWhenAnEditorSendsIt(String field, String json,
			Object expected) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		Webhook webhook = aWebhookWithParameters(owner, workflow);
		Map<String, @Nullable Object> before = read(editor, webhook.key());

		MvcTestResult change = change(editor, webhook, "{\"" + field + "\": " + json + "}");

		Map<String, @Nullable Object> changed = new HashMap<>(before);
		changed.put(field, expected);
		assertThat(changed).as("the read form after the change").isNotEqualTo(before);
		assertThat(WebhookRequests.fieldsOf(change)).as("the response of the change").isEqualTo(changed);
		assertThat(read(editor, webhook.key())).as("the read after the change").isEqualTo(changed);
	}

	static Stream<Arguments> changesOf1Field() {
		return Stream.of(arguments("name", "\"Shop\"", "Shop"), arguments("enabled", "false", false),
				arguments("callForm", "\"link-only\"", LINK_ONLY),
				arguments("parameters", THE_HOST,
						List.of(Map.of("in", "query", "path", "$.host", "type", "text", "required", true))),
				arguments("parameters", "[]", List.of()));
	}

	@Test
	void changeAppliesToTheNextCallWhenTheBodyHasEachField() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowOf(owner), false, LINK_AND_KEY);

		MvcTestResult change = change(owner, webhook, "{\"name\": \"Shop\", \"enabled\": true, \"callForm\": \"link-only\","
				+ " \"parameters\": " + THE_HOST + "}");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(owner, webhook.key())).containsEntry("name", "Shop");
		assertThat(WebhookCalls.incorrectParametersOf(calls().withTheLink("GET", webhook)))
			.containsExactly("query.$.host");
		WebhookCalls.assertStartedARun(mvc, calls().send("GET", webhook.link() + "?host=srv1", Map.of(), ""));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{}", "{\"name\": null}", "{\"enabled\": null}", "{\"callForm\": null}",
			"{\"parameters\": null}" })
	void changeGivesTheReadFormAndChangesNothingWhenTheBodyHasNoValue(String json) {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhookWithParameters(owner, aWorkflowOf(owner));
		assertThat(change(owner, webhook, "{\"enabled\": false, \"callForm\": \"link-only\"}"))
			.as("the change away from the defaults of a make").hasStatusOk();
		Map<String, @Nullable Object> before = read(owner, webhook.key());
		List<Document> storedBefore = webhookDocuments();

		MvcTestResult change = change(owner, webhook, json);

		assertThat(WebhookRequests.fieldsOf(change)).as("the response of the change").isEqualTo(before);
		assertThat(webhookDocuments()).as("the stored webhooks").isEqualTo(storedBefore);
	}

	/// A write of the fields that the body does not have would undo the switch-off of a move to a new owner, or bring an
	/// old access key back.
	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void changeKeepsTheOtherFieldsOfAnotherWriteWhenTheBodyHasOnlyTheName(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, LINK_AND_KEY);
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> setDirectly(webhook.key(),
						new Document("enabled", false).append("accessKeyHash", "hash-of-the-other-write")),
				workflow);

		MvcTestResult change = change(owner, webhook, TO_SHOP);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(webhookDocuments()).as("the stored webhooks")
			.singleElement()
			.satisfies(stored -> assertThat(stored).containsEntry("name", "Shop")
				.containsEntry("enabled", false)
				.containsEntry("accessKeyHash", "hash-of-the-other-write"));
	}

	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void changeGivesWebhookNotFoundAndKeepsNoWebhookWhenAnotherWriteDeletesTheWebhook(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, LINK_AND_KEY);
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> assertThat(
						mongo.getCollection(WEBHOOKS).deleteOne(new Document("_id", webhook.key())).getDeletedCount())
					.as("the deleted webhooks").isEqualTo(1L),
				workflow);

		MvcTestResult change = change(owner, webhook, TO_SHOP);

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "webhook-not-found");
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(webhookDocuments()).as("the stored webhooks").isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			"callForm": "link-only", "name": ""                                | name               | wrong-form
			"callForm": "link-only", "name": 5                                 | name               | wrong-type
			"callForm": "link-only", "enabled": "yes"                          | enabled            | wrong-type
			"name": "Shop", "callForm": "signed"                               | signature          | missing-field
			"name": "Shop", "callForm": 5                                      | callForm           | wrong-type
			"name": "Shop", "parameters": {}                                   | parameters         | wrong-type
			"name": "Shop", "parameters": [ { "in": "body", "path": "$.id" } ] | parameters[0].type | missing-field
			"name": "Shop", "workflow": "4d1e90"                               | workflow           | unknown-field
			"name": "Shop", "accessKey": "my-secret"                           | accessKey          | unknown-field
			"name": "Shop", "colour": "red"                                    | colour             | unknown-field
			""")
	void changeGivesStatus400AndNamesTheFieldAndChangesNothingWhenAFieldIsIncorrect(String fields, String field,
			String problem) {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, LINK_AND_KEY);
		List<Document> before = webhookDocuments();

		MvcTestResult change = change(owner, webhook, "{" + fields + "}");

		WebhookRequests.assertNamesOnly(change, field, problem);
		assertThat(webhookDocuments()).as("the stored webhooks").isEqualTo(before);
	}

	/// The workflow key of the webhook itself is no exception.
	@Test
	void changeNamesEachIncorrectFieldWhenTheBodyHasMoreThan1() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, LINK_AND_KEY);

		MvcTestResult change = change(owner, webhook, WebhookRequests.makeBody(workflow, "", true, "signed"));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-webhook");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(change), "$.errors[*].field")).as("errors")
			.containsExactlyInAnyOrder("workflow", "name", "signature");
	}

	/// No webhook has the key: the form of the body comes before the key.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "[]", "{\"name\": \"Ticket system\", \"name\": \"Shop\"}" })
	void changeGivesInvalidWebhookBodyWhenTheBodyIsNotExactly1JsonObject(String json) {
		MvcTestResult change = WebhookRequests.change(mvc, aMember().sessionJwt(), UNKNOWN_KEY, json);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-webhook-body");
	}

	@Test
	void changeGivesStatus413OnlyWhenTheBodyIsLargerThan64Kb() {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, LINK_AND_KEY);
		String largest = TO_SHOP + " ".repeat(LIMIT_BYTES - TO_SHOP.length());

		MvcTestResult ofALarger = change(owner, webhook, largest + " ");
		Map<String, @Nullable Object> afterTheLarger = read(owner, webhook.key());
		MvcTestResult ofTheLargest = change(owner, webhook, largest);

		LoginRequests.assertProblem(ofALarger, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(afterTheLarger).as("the read after the larger body").containsEntry("name", WebhookCalls.NAME);
		assertThat(ofTheLargest).as("a body of 64 KB").hasStatusOk();
	}

	/// The key comes before the fields, so an incorrect field gives the same response.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { TO_SHOP, "{\"name\": \"\"}" })
	void changeGivesWebhookNotFoundWhenNoWebhookHasTheKey(String json) {
		MvcTestResult change = WebhookRequests.change(mvc, aMember().sessionJwt(), UNKNOWN_KEY, json);

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "webhook-not-found");
	}

	@Test
	void changeGivesAccessDeniedAndNotTheErrorOfTheFieldWhenTheSenderHasOnlyView() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, reader, "view");
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, LINK_AND_KEY);

		MvcTestResult change = change(reader, webhook, "{\"name\": \"\"}");

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
	}

	private MvcTestResult change(LoggedInUser sender, Webhook webhook, String json) {
		return WebhookRequests.change(mvc, sender.sessionJwt(), webhook.key(), json);
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, reader.sessionJwt(), key));
	}

	private void setDirectly(String key, Document fields) {
		assertThat(mongo.getCollection(WEBHOOKS)
			.updateOne(new Document("_id", key), new Document("$set", fields))
			.getModifiedCount()).as("the webhooks that the other write changed").isEqualTo(1L);
	}

	private List<Document> webhookDocuments() {
		return mongo.getCollection(WEBHOOKS).find().into(new ArrayList<>());
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(LoggedInUser owner, String callForm) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowOf(owner), callForm);
	}

	private Webhook aWebhookWithParameters(LoggedInUser owner, String workflow) {
		return WebhookCalls.makeWithParameters(mvc, owner.sessionJwt(), workflow, LINK_AND_KEY, THE_TICKET_ID);
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser user, String level) {
		String entry = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, entry)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
