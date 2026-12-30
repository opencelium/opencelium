package io.opencelium.core.trigger.webhook;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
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

/// Without the print of a failed request: the body of a response has the access key. For the same reason, an assertion
/// about the access key compares inside and shows no value.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(StepBeforeTheBody.class)
class WebhookNewAccessKeyIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String HASH = "accessKeyHash";

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String LINK_ONLY = "link-only";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookNewAccessKeyIntegrationTest.class, () -> dataDir);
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

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { LINK_AND_KEY, LINK_ONLY })
	void callGives404WithTheOldAccessKeyAndStartsARunWithTheNewOneWhenAnEditorReplacedTheAccessKey(String callForm)
			throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor);
		Webhook old = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, callForm);
		WebhookCalls.assertStartedARun(mvc, call(old, callForm));

		Webhook replaced = withANewAccessKey(editor, old);

		WebhookCalls.assertNotFound(call(old, callForm));
		WebhookCalls.assertStartedARun(mvc, call(replaced, callForm));
	}

	@Test
	void callGives404WithTheFirstNewAccessKeyWhenASecondRequestReplacedIt() throws Exception {
		LoggedInUser owner = aMember();
		Webhook made = aWebhook(owner, true);

		Webhook first = withANewAccessKey(owner, made);
		Webhook second = withANewAccessKey(owner, made);

		WebhookCalls.assertNotFound(calls().withTheHeader(made));
		WebhookCalls.assertNotFound(calls().withTheHeader(first));
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(second));
	}

	/// Core compares the access key before it reads the body, so the new access key comes after that comparison.
	@Test
	void callGives404AndStartsNoRunWhenTheAccessKeyIsReplacedBeforeTheBodyOfTheCall() throws Exception {
		LoggedInUser owner = aMember();
		Webhook old = aWebhook(owner, true);
		long before = StoredRuns.count(mongo);
		AtomicReference<Webhook> replaced = new AtomicReference<>();
		body.set(() -> replaced.set(withANewAccessKey(owner, old)));

		HttpResponse<String> call = calls().send("POST", old.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, old.accessKey()), "ticket 4711");

		assertThat(replaced.get()).as("the webhook with the new access key before the body").isNotNull();
		WebhookCalls.assertNotFound(call);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(replaced.get()));
	}

	@Test
	void replaceShowsTheNewAccessKey1TimeWithThePathOfTheCallAndTheReadDoesNotShowItWhenTheSenderOwnsTheWorkflow() {
		LoggedInUser owner = aMember();
		String key = aWebhook(owner, true).key();

		MvcTestResult replacement = WebhookRequests.replaceTheAccessKey(mvc, owner.sessionJwt(), key);

		String accessKey = WebhookRequests.newAccessKeyOf(replacement);
		assertThat(Pattern.compile(accessKey, Pattern.LITERAL)
			.matcher(LoginRequests.bodyOf(replacement))
			.results()
			.count()).as("the number of the access keys in the response").isEqualTo(1L);
		assertThat(WebhookRequests.withoutTheAccessKey(replacement)).as("the other fields of the response")
			.containsEntry("callPath", "/api/webhooks/" + key + "/call");
		MvcTestResult read = WebhookRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read").hasStatusOk();
		assertThat(LoginRequests.bodyOf(read).contains(accessKey)).as("the access key in the read").isFalse();
	}

	/// An HTTP client or a proxy can keep a copy of the response.
	@Test
	void replaceGivesTheHeaderCacheControlNoStoreWhenTheResponseHasTheAccessKey() {
		LoggedInUser owner = aMember();

		MvcTestResult replacement = WebhookRequests.replaceTheAccessKey(mvc, owner.sessionJwt(),
				aWebhook(owner, true).key());

		assertThat(replacement).hasStatusOk();
		assertThat(replacement.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).as("the header Cache-Control")
			.singleElement()
			.isEqualTo("no-store");
	}

	@ParameterizedTest(name = "enabled: {0}")
	@ValueSource(booleans = { true, false })
	void replaceChangesOnlyTheHashOfTheAccessKeyWhenTheWebhookIsOnOrOff(boolean enabled) {
		LoggedInUser owner = aMember();
		Webhook old = aWebhook(owner, enabled);
		Map<String, @Nullable Object> readBefore = read(owner, old.key());
		Document storedBefore = webhookDocument(old.key());

		String accessKey = withANewAccessKey(owner, old).accessKey();

		Document stored = webhookDocument(old.key());
		assertThat(stored.getString(HASH)).as("the stored hash").isNotEqualTo(storedBefore.getString(HASH));
		assertThat(new Document(stored).append(HASH, null)).as("the other stored fields")
			.isEqualTo(new Document(storedBefore).append(HASH, null));
		assertThat(read(owner, old.key())).as("the read").isEqualTo(readBefore).containsEntry("enabled", enabled);
		for (String collection : mongo.getCollectionNames()) {
			boolean hasTheAccessKey = mongo.getCollection(collection)
				.find()
				.into(new ArrayList<>())
				.stream()
				.anyMatch(document -> document.toJson().contains(accessKey));
			assertThat(hasTheAccessKey).as("the access key in the collection %s", collection).isFalse();
		}
	}

	/// The other write can be the switch-off of a move to a new owner.
	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void replaceKeepsTheSwitchOffWhenAnotherWriteSwitchesTheWebhookOff(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		Webhook old = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, LINK_AND_KEY);
		String hashBefore = webhookDocument(old.key()).getString(HASH);
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> assertThat(mongo.getCollection(WEBHOOKS)
					.updateOne(new Document("_id", old.key()), new Document("$set", new Document("enabled", false)))
					.getModifiedCount()).as("the webhooks that the other write changed").isEqualTo(1L),
				workflow);

		withANewAccessKey(owner, old);

		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(webhookDocument(old.key())).as("the stored webhook").containsEntry("enabled", false);
		assertThat(webhookDocument(old.key()).getString(HASH)).as("the stored hash").isNotEqualTo(hashBefore);
	}

	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void replaceGivesWebhookNotFoundAndKeepsNoWebhookWhenAnotherWriteDeletesTheWebhook(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String key = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, LINK_AND_KEY).key();
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> assertThat(mongo.getCollection(WEBHOOKS).deleteOne(new Document("_id", key)).getDeletedCount())
					.as("the deleted webhooks").isEqualTo(1L),
				workflow);

		MvcTestResult replacement = WebhookRequests.replaceTheAccessKey(mvc, owner.sessionJwt(), key);

		LoginRequests.assertProblem(replacement, HttpStatus.NOT_FOUND, "webhook-not-found");
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(mongo.getCollection(WEBHOOKS).countDocuments()).as("the stored webhooks").isZero();
	}

	@Test
	void replaceGivesWebhookNotFoundWhenNoWebhookHasTheKey() {
		MvcTestResult replacement = WebhookRequests.replaceTheAccessKey(mvc, aMember().sessionJwt(), "7c20e1");

		LoginRequests.assertProblem(replacement, HttpStatus.NOT_FOUND, "webhook-not-found");
	}

	private Webhook withANewAccessKey(LoggedInUser sender, Webhook old) {
		return new Webhook(old.key(),
				WebhookRequests.newAccessKeyOf(WebhookRequests.replaceTheAccessKey(mvc, sender.sessionJwt(), old.key())));
	}

	private HttpResponse<String> call(Webhook webhook, String callForm) throws Exception {
		return callForm.equals(LINK_ONLY) ? calls().withTheLink("GET", webhook) : calls().withTheHeader(webhook);
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, reader.sessionJwt(), key));
	}

	private Document webhookDocument(String key) {
		List<Document> stored = mongo.getCollection(WEBHOOKS).find(new Document("_id", key)).into(new ArrayList<>());
		assertThat(stored).as("the stored webhooks with the key").hasSize(1);
		return stored.getFirst();
	}

	private Webhook aWebhook(LoggedInUser owner, boolean enabled) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowOf(owner), enabled, LINK_AND_KEY);
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser editor) {
		String entry = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit");
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, entry)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
