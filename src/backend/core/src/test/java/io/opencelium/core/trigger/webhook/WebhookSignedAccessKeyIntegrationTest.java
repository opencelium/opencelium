package io.opencelium.core.trigger.webhook;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.SignedWebhookRequests.SignedWebhook;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;

/// A `signed` webhook accepts no access key, also not a correct one. Without the print of a failed request: the body of a
/// make has the signature key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookSignedAccessKeyIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookSignedAccessKeyIntegrationTest.class, () -> dataDir);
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

	private LoggedInUser owner;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	enum Sent {

		NOTHING, EMPTY, AN_ACCESS_KEY, THE_SIGNATURE_KEY

	}

	/// A difference would tell an unknown caller that the webhook exists, and an unknown caller must not change the count.
	@ParameterizedTest(name = "enabled: {0}, {1}, link: {2}, header: {3}")
	@CsvSource({ "true, POST, NOTHING, AN_ACCESS_KEY", "true, POST, NOTHING, THE_SIGNATURE_KEY",
			"true, POST, NOTHING, EMPTY", "true, POST, NOTHING, NOTHING", "true, POST, AN_ACCESS_KEY, NOTHING",
			"true, GET, AN_ACCESS_KEY, NOTHING", "true, GET, THE_SIGNATURE_KEY, NOTHING",
			"false, POST, NOTHING, AN_ACCESS_KEY", "false, GET, AN_ACCESS_KEY, NOTHING" })
	void callGivesTheResponseOfAnUnknownWebhookAndDoesNotCountWhenASignedWebhookGetsAnAccessKey(boolean enabled,
			String method, Sent inTheLink, Sent inTheHeader) throws Exception {
		SignedWebhook webhook = SignedWebhookRequests.make(mvc, owner.sessionJwt(), aWorkflow());
		assertThat(WebhookRequests.change(mvc, owner.sessionJwt(), webhook.key(), "{\"enabled\": " + enabled + "}"))
			.as("the switch").hasStatusOk();
		long runsBefore = StoredRuns.count(mongo);

		HttpResponse<String> call = call(webhook.key(), webhook, method, inTheLink, inTheHeader);
		HttpResponse<String> ofAnUnknownWebhook = call("no-webhook", webhook, method, inTheLink, inTheHeader);

		assertThat(call.statusCode()).as("the status code of the call").isEqualTo(404);
		assertThat(WebhookCalls.answerOf(call)).as("the answer").isEqualTo(WebhookCalls.answerOf(ofAnUnknownWebhook));
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertThat(WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), webhook.key())))
			.containsEntry("refused", WebhookRequests.noRefusedCall());
	}

	/// Only the call form stops this call, because the access key is correct.
	@ParameterizedTest(name = "in the link: {0}")
	@ValueSource(booleans = { false, true })
	void callGivesStatus404AndCountsWhenASignedWebhookGetsItsNewAccessKey(boolean inTheLink) throws Exception {
		SignedWebhook signed = SignedWebhookRequests.make(mvc, owner.sessionJwt(), aWorkflow());
		String accessKey = WebhookRequests
			.newAccessKeyOf(WebhookRequests.replaceTheAccessKey(mvc, owner.sessionJwt(), signed.key()));
		Webhook webhook = new Webhook(signed.key(), accessKey);
		long runsBefore = StoredRuns.count(mongo);

		WebhookCalls calls = new WebhookCalls(port);
		WebhookCalls.assertNotFound(inTheLink ? calls.withTheLink("POST", webhook) : calls.withTheHeader(webhook));

		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertThat(WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), signed.key())))
			.extractingByKey("refused", InstanceOfAssertFactories.MAP)
			.containsEntry("count", 1)
			.containsEntry("code", "wrong-call-form");
	}

	private HttpResponse<String> call(String key, SignedWebhook webhook, String method, Sent inTheLink, Sent inTheHeader)
			throws Exception {
		String path = new Webhook(key, "").callPath()
				+ (inTheLink == Sent.NOTHING ? "" : "/" + textOf(inTheLink, webhook));
		Map<String, String> headers = inTheHeader == Sent.NOTHING ? Map.of()
				: Map.of(WebhookCalls.ACCESS_KEY_HEADER, textOf(inTheHeader, webhook));
		return new WebhookCalls(port).send(method, path, headers, "");
	}

	private static String textOf(Sent sent, SignedWebhook webhook) {
		return switch (sent) {
			case NOTHING -> throw new IllegalArgumentException("The call has no access key here.");
			case EMPTY -> "";
			case AN_ACCESS_KEY -> AccessKey.make().text();
			case THE_SIGNATURE_KEY -> webhook.signatureKey();
		};
	}

	/// A webhook can be without the key of the new call form, and a change makes no key: then no call could be correct.
	@ParameterizedTest(name = "from {0} to {1}")
	@CsvSource({ "signed, link-only", "signed, link-and-key", "link-only, signed", "link-and-key, signed" })
	void changeGivesStatus400AndChangesNothingWhenItChangesTheCallFormToOrFromSigned(String callForm, String next) {
		MvcTestResult make = WebhookRequests.make(mvc, owner.sessionJwt(), SignedWebhookRequests.makeBodyWith(aWorkflow(),
				"\"callForm\": \"" + callForm + "\", \"signature\": " + GITHUB_SIGNATURE));
		String key = WebhookRequests.keyOf(make);
		List<Document> webhooksBefore = documentsOf(WEBHOOKS);
		List<Document> secretsBefore = documentsOf(StoredGlobalVariables.SECRETS_COLLECTION);

		MvcTestResult change = WebhookRequests.change(mvc, owner.sessionJwt(), key,
				"{\"name\": \"Shop\", \"callForm\": \"" + next + "\"}");

		assertThat(WebhookRequests.incorrectFieldsOf(change)).as("errors").containsExactly("callForm");
		assertThat(documentsOf(WEBHOOKS)).as("the stored webhooks").isEqualTo(webhooksBefore);
		assertThat(documentsOf(StoredGlobalVariables.SECRETS_COLLECTION)).as("the secrets of the tenant")
			.isEqualTo(secretsBefore);
	}

	private List<Document> documentsOf(String collection) {
		return mongo.getCollection(collection).find().into(new ArrayList<>());
	}

	private String aWorkflow() {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

}
