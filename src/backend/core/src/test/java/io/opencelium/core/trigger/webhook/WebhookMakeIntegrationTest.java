package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has the access key. For the same reason, an assertion
/// about the access key compares inside and shows no value.
@MongoIntegrationTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
class WebhookMakeIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	private static final String SELF_HOST = "self-host-tenant";

	private static final String NAME = "Ticket system";

	private static final int LIMIT_BYTES = 65_536;

	private static final String SPRING = "org.springframework";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookMakeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
		mongo.getCollection(WEBHOOK_TENANTS).deleteMany(new Document());
	}

	@ParameterizedTest(name = "{0}, enabled: {1}")
	@CsvSource({ "link-and-key, true", "link-only, false" })
	void makeShowsTheAccessKey1TimeAndTheReadDoesNotShowItWhenTheSenderOwnsTheWorkflow(String callForm,
			boolean enabled) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);

		MvcTestResult make = WebhookRequests.make(mvc, owner.sessionJwt(),
				WebhookRequests.makeBody(workflow, NAME, enabled, callForm));

		String key = WebhookRequests.keyOf(make);
		String accessKey = WebhookRequests.accessKeyOf(make);
		Map<String, @Nullable Object> readForm = new HashMap<>(Map.of("key", key, "workflow",
				Map.of("key", workflow, "name", "Sync tickets"), "name", NAME, "enabled", enabled, "callForm", callForm,
				"parameters", List.of(), "callPath", "/api/webhooks/" + key + "/call", "access", "admin", "refused",
				WebhookRequests.noRefusedCall()));
		readForm.put("lastRun", null);
		readForm.put("signature", null);
		assertThat(Pattern.compile(accessKey, Pattern.LITERAL).matcher(LoginRequests.bodyOf(make)).results().count())
			.as("the number of the access keys in the make").isEqualTo(1L);
		assertThat(WebhookRequests.withoutTheAccessKey(make)).as("the other fields of the make").isEqualTo(readForm);
		assertThat(read(owner, key)).as("the read").isEqualTo(readForm);
	}

	/// An HTTP client or a proxy can keep a copy of the response.
	@Test
	void makeGivesTheHeaderCacheControlNoStoreWhenTheResponseHasTheAccessKey() {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, aWorkflowOf(owner));

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertThat(make.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).as("the header Cache-Control")
			.singleElement()
			.isEqualTo("no-store");
	}

	@Test
	void makeGivesAWebhookThatIsOnWithLinkAndKeyWhenTheBodyHasNoOptionalField() {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, aWorkflowOf(owner));

		assertThat(read(owner, WebhookRequests.keyOf(make))).containsEntry("enabled", true)
			.containsEntry("callForm", "link-and-key")
			.containsEntry("parameters", List.of());
	}

	@Test
	void makeGivesEachWebhookItsOwnKeyAndAccessKeyWhen2WebhooksOfAWorkflowHaveTheSameName() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);

		MvcTestResult first = make(owner, workflow);
		MvcTestResult second = make(owner, workflow);

		assertThat(WebhookRequests.keyOf(second)).as("the second webhook key")
			.isNotEqualTo(WebhookRequests.keyOf(first));
		boolean sameAccessKey = WebhookRequests.accessKeyOf(second).equals(WebhookRequests.accessKeyOf(first));
		assertThat(sameAccessKey).as("the 2 access keys are the same").isFalse();
		assertThat(read(owner, WebhookRequests.keyOf(first))).containsEntry("name", NAME);
		assertThat(read(owner, WebhookRequests.keyOf(second))).containsEntry("name", NAME);
	}

	@Test
	void makeKeepsOnlyTheHashOfTheAccessKeyWhenItKeepsTheWebhook() {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, aWorkflowOf(owner));

		String accessKey = WebhookRequests.accessKeyOf(make);
		assertThat(mongo.getCollection(WEBHOOKS).find()).as("the stored webhooks")
			.singleElement()
			.satisfies(stored -> assertThat(stored).containsEntry("_id", WebhookRequests.keyOf(make))
				.containsEntry("tenantId", SELF_HOST)
				.containsValue(new AccessKey(accessKey).hash()));
		for (String collection : mongo.getCollectionNames()) {
			boolean hasTheAccessKey = documentsOf(collection).stream()
				.anyMatch(stored -> stored.toJson().contains(accessKey));
			assertThat(hasTheAccessKey).as("the access key in the collection %s", collection).isFalse();
		}
	}

	/// A call has no session JWT, so core must find its tenant without a look into the database of each tenant.
	@Test
	void makeKeepsOnlyTheKeyAndTheTenantAsDataOfTheInstallation() {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, aWorkflowOf(owner));

		List<Document> entries = documentsOf(WEBHOOK_TENANTS);
		entries.forEach(entry -> entry.remove("_class"));
		assertThat(entries).map(entry -> Set.copyOf(entry.values()))
			.containsExactly(Set.of(WebhookRequests.keyOf(make), SELF_HOST));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			"name": "Ticket system", "enabled": "yes"                                   | enabled            | wrong-type
			"name": "Ticket system", "callForm": "open"                                 | callForm           | wrong-form
			"name": "Ticket system", "parameters": {}                                   | parameters         | wrong-type
			"name": "Ticket system", "parameters": [ { "in": "body", "path": "$.id" } ] | parameters[0].type | missing-field
			"name": "Ticket system", "accessKey": "my-secret"                           | accessKey          | unknown-field
			"enabled": true                                                             | name               | missing-field
			""")
	void makeGivesStatus400AndNamesTheFieldWhenAFieldIsIncorrect(String fields, String field, String problem) {
		LoggedInUser owner = aMember();
		String body = "{\"workflow\": \"" + aWorkflowOf(owner) + "\", " + fields + "}";

		MvcTestResult make = WebhookRequests.make(mvc, owner.sessionJwt(), body);

		WebhookRequests.assertNamesOnly(make, field, problem);
		assertThatNothingIsStored();
	}

	@Test
	void makeGivesStatus400AndNamesWorkflowWhenTheBodyHasNoWorkflowKey() {
		MvcTestResult make = WebhookRequests.make(mvc, aMember().sessionJwt(), "{\"name\": \"" + NAME + "\"}");

		WebhookRequests.assertNamesOnly(make, "workflow", "missing-field");
		assertThatNothingIsStored();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "[]", "{\"name\": \"Ticket system\", \"name\": \"Shop\"}" })
	void makeGivesInvalidWebhookBodyWhenTheBodyIsNotExactly1JsonObject(String body) {
		MvcTestResult make = WebhookRequests.make(mvc, aMember().sessionJwt(), body);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-webhook-body");
	}

	@Test
	void makeGivesStatus413OnlyWhenTheBodyIsLargerThan64Kb() {
		LoggedInUser owner = aMember();
		String body = WebhookRequests.makeBody(aWorkflowOf(owner), NAME);
		String largest = body + " ".repeat(LIMIT_BYTES - body.length());

		MvcTestResult ofTheLargest = WebhookRequests.make(mvc, owner.sessionJwt(), largest);
		MvcTestResult ofALarger = WebhookRequests.make(mvc, owner.sessionJwt(), largest + " ");

		assertThat(ofTheLargest).as("a body of 64 KB").hasStatus(HttpStatus.CREATED);
		LoginRequests.assertProblem(ofALarger, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(documentsOf(WEBHOOKS)).as("the stored webhooks").hasSize(1);
	}

	@Test
	void makeWrites1LogLineWithTheKeysAndTheUsernameOfTheSenderWhenAnEditorMakesTheWebhook(CapturedOutput output) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		String share = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit");
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, share)).as("the share").hasStatusOk();

		String key = WebhookRequests.keyOf(make(editor, workflow));

		assertThat(output.getAll().lines().filter(line -> line.contains(key))).as("the log lines with the webhook key")
			.singleElement()
			.asString()
			.contains(" INFO ", workflow, LoginRequests.usernameOf(mongo, editor));
	}

	/// Spring writes the text of the response body to the log at the levels DEBUG and TRACE.
	@Test
	void makeWritesNoAccessKeyToTheLogWhenTheLoggersOfSpringAreAtTrace(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		logging.setLogLevel(SPRING, LogLevel.TRACE);
		MvcTestResult make;
		try {
			make = make(owner, workflow);
		}
		finally {
			// The log level belongs to the JVM, so it must not stay for the next test class.
			logging.setLogLevel(SPRING, null);
		}

		String accessKey = WebhookRequests.accessKeyOf(make);
		boolean hasTheBody = output.getAll().lines().anyMatch(line -> line.contains("Writing ["));
		assertThat(hasTheBody).as("a log line with the text of the response body").isTrue();
		assertThat(output.getAll().contains(accessKey)).as("the access key in the log").isFalse();
	}

	private MvcTestResult make(LoggedInUser sender, String workflow) {
		return WebhookRequests.make(mvc, sender.sessionJwt(), WebhookRequests.makeBody(workflow, NAME));
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, reader.sessionJwt(), key));
	}

	private void assertThatNothingIsStored() {
		assertThat(documentsOf(WEBHOOKS)).as("the stored webhooks").isEmpty();
		assertThat(documentsOf(WEBHOOK_TENANTS)).as("the webhook keys of the installation").isEmpty();
	}

	private List<Document> documentsOf(String collection) {
		return mongo.getCollection(collection).find().into(new ArrayList<>());
	}

	private String aWorkflowOf(LoggedInUser owner) {
		String workflow = WorkflowFixture.withoutARequest().put("name", "Sync tickets").toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
