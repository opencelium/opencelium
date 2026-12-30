package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.SignedWebhookRequests.SignedWebhook;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static io.opencelium.core.testsupport.SignedWebhookRequests.SHOPIFY_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

/// Without the print of a failed request: the body of a make has the signature key. For the same reason, an assertion
/// about the signature key compares inside and shows no value.
@MongoIntegrationTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookSignedMakeIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	private static final String SIGNED = "signed";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookSignedMakeIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	TenantDocuments documents;

	@MockitoSpyBean
	SecretProvider secrets;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	private StoredGlobalVariables storage;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
		mongo.getCollection(WEBHOOK_TENANTS).deleteMany(new Document());
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("signaturesWithoutASignatureKey")
	void makeShowsTheSignatureKey1TimeAndNoReadShowsItWhenAnEditorMakesASignedWebhook(String fields,
			Map<String, @Nullable Object> signature) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");

		MvcTestResult make = make(editor, SignedWebhookRequests.makeBodyWith(workflow, "\"callForm\": \"signed\", " + fields));

		String key = WebhookRequests.keyOf(make);
		String signatureKey = SignedWebhookRequests.signatureKeyOf(make);
		Map<String, @Nullable Object> readForm = readFormOf(key, workflow, signature);
		assertThat(Pattern.compile(signatureKey, Pattern.LITERAL).matcher(LoginRequests.bodyOf(make)).results().count())
			.as("the number of the signature keys in the make").isEqualTo(1L);
		assertThat(SignedWebhookRequests.withoutTheSignatureKey(make)).as("the other fields of the make")
			.isEqualTo(readForm);
		assertThat(read(editor, key)).as("the read").isEqualTo(readForm);
		assertThat(WebhookRequests.entriesOf(WebhookRequests.list(mvc, editor.sessionJwt()))).as("the list")
			.containsExactly(readForm);
	}

	static Stream<Arguments> signaturesWithoutASignatureKey() {
		Map<String, @Nullable Object> ofGitHub = Map.of("header", "X-Hub-Signature-256", "prefix", "sha256=", "encoding",
				"hex");
		Map<String, @Nullable Object> ofShopify = new HashMap<>(
				Map.of("header", "X-Shopify-Hmac-Sha256", "encoding", "base64"));
		ofShopify.put("prefix", null);
		return Stream.of(arguments("\"signature\": " + GITHUB_SIGNATURE, ofGitHub),
				arguments("\"signature\": " + SHOPIFY_SIGNATURE, ofShopify),
				arguments("\"signature\": " + GITHUB_SIGNATURE + ", \"signatureKey\": null", ofGitHub));
	}

	/// An HTTP client or a proxy can keep a copy of the response.
	@Test
	void makeGivesTheHeaderCacheControlNoStoreWhenTheResponseHasTheSignatureKey() {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, SignedWebhookRequests.makeBody(aWorkflowOf(owner), GITHUB_SIGNATURE));

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertThat(make.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).as("the header Cache-Control")
			.singleElement()
			.isEqualTo("no-store");
	}

	/// 32 bytes have 43 characters in the form of Base64 for a URL.
	@Test
	void makeGivesEachWebhookItsOwnSignatureKeyOf32BytesWhenTheBodyHasNone() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);

		String first = SignedWebhookRequests.make(mvc, owner.sessionJwt(), workflow).signatureKey();
		String second = SignedWebhookRequests.make(mvc, owner.sessionJwt(), workflow).signatureKey();

		boolean eachHasTheForm = Stream.of(first, second).allMatch(text -> text.matches("[A-Za-z0-9_-]{43}"));
		assertThat(eachHasTheForm).as("each signature key has the form").isTrue();
		assertThat(second.equals(first)).as("the 2 signature keys are the same").isFalse();
	}

	@ParameterizedTest(name = "{0} characters")
	@ValueSource(ints = { 16, 256 })
	void makeAndTheReadsDoNotShowTheSignatureKeyWhenTheBodyHasOne(int characters) {
		LoggedInUser owner = aMember();
		String signatureKey = SignedWebhookRequests.aSignatureKey(characters);

		MvcTestResult make = make(owner,
				SignedWebhookRequests.makeBody(aWorkflowOf(owner), GITHUB_SIGNATURE, signatureKey));

		String key = WebhookRequests.keyOf(make);
		MvcTestResult read = WebhookRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult list = WebhookRequests.list(mvc, owner.sessionJwt());
		for (MvcTestResult response : List.of(make, read, list)) {
			SignedWebhookRequests.assertShowsNoSignatureKey(response, signatureKey);
		}
		assertThat(WebhookRequests.fieldsOf(read)).as("the read").containsEntry("callForm", SIGNED);
		assertThat(WorkflowRequests.fieldsOf(make)).as("the fields of the make").isEqualTo(WebhookRequests.fieldsOf(read));
		assertThat(WebhookRequests.entriesOf(list)).as("the list").containsExactly(WebhookRequests.fieldsOf(read));
	}

	/// The other system calculates with the UTF-8 form of the text that a person types.
	@ParameterizedTest(name = "the body has the signature key: {0}")
	@ValueSource(booleans = { false, true })
	void makeKeepsTheSignatureKeyOnlyAs1SecretOfTheTenantWhenTheWebhookIsSigned(boolean typed) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		Set<String> secretsBefore = storage.secretIds();
		String typedKey = "Schlüssel € " + SignedWebhookRequests.aSignatureKey(40);

		MvcTestResult make = make(owner, typed ? SignedWebhookRequests.makeBody(workflow, GITHUB_SIGNATURE, typedKey)
				: SignedWebhookRequests.makeBody(workflow, GITHUB_SIGNATURE));

		String key = WebhookRequests.keyOf(make);
		String signatureKey = typed ? typedKey : SignedWebhookRequests.signatureKeyOf(make);
		Set<String> newSecrets = new HashSet<>(storage.secretIds());
		newSecrets.removeAll(secretsBefore);
		assertThat(newSecrets).as("the new secrets of the tenant").hasSize(1);
		String secretId = newSecrets.iterator().next();
		assertThat(storage.plaintextOf(secretId).equals(signatureKey)).as("the secret is the signature key").isTrue();
		assertThat(StoredGlobalVariables.names(stored(key), secretId)).as("the stored webhook names the secret").isTrue();
		assertThat(stored(key).get("accessKeyHash")).as("the hash of an access key in the stored webhook").isNull();
		for (String collection : mongo.getCollectionNames()) {
			boolean hasTheSignatureKey = documentsOf(collection).stream()
				.anyMatch(document -> document.toJson().contains(signatureKey));
			assertThat(hasTheSignatureKey).as("the signature key in the collection %s", collection).isFalse();
		}
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "link-and-key", "link-only" })
	void makeShowsTheAccessKeyAndKeepsTheSignatureWithoutASignatureKeyWhenTheCallFormIsNotSigned(String callForm) {
		LoggedInUser owner = aMember();
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = make(owner, SignedWebhookRequests.makeBodyWith(aWorkflowOf(owner),
				"\"callForm\": \"" + callForm + "\", \"signature\": " + GITHUB_SIGNATURE));

		String key = WebhookRequests.keyOf(make);
		WebhookRequests.accessKeyOf(make);
		Map<String, @Nullable Object> read = read(owner, key);
		assertThat(read).as("the read").containsEntry("callForm", callForm)
			.containsEntry("signature",
					Map.of("header", "X-Hub-Signature-256", "prefix", "sha256=", "encoding", "hex"));
		assertThat(WebhookRequests.withoutTheAccessKey(make)).as("the other fields of the make").isEqualTo(read);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			"callForm": "signed"                                                                          | signature        | missing-field
			"callForm": "signed", "signature": null                                                       | signature        | missing-field
			"callForm": "signed", "signature": { "header": "X-Webhook-Access-Key", "encoding": "hex" }    | signature.header | wrong-form
			"callForm": "link-only", "signature": { "header": "x-webhook-access-key", "encoding": "hex" } | signature.header | wrong-form
			""")
	void makeGivesStatus400AndKeepsNothingWhenTheSignatureIsMissingOrIncorrect(String fields, String field,
			String problem) {
		LoggedInUser owner = aMember();
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = make(owner, SignedWebhookRequests.makeBodyWith(aWorkflowOf(owner), fields));

		WebhookRequests.assertNamesOnly(make, field, problem);
		assertThatNothingIsKept(secretsBefore);
	}

	@ParameterizedTest(name = "{0} characters")
	@ValueSource(ints = { 15, 257 })
	void makeGivesStatus400AndKeepsNothingWhenTheLengthOfTheSignatureKeyIsIncorrect(int characters) {
		LoggedInUser owner = aMember();
		String signatureKey = SignedWebhookRequests.aSignatureKey(characters);
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = make(owner,
				SignedWebhookRequests.makeBody(aWorkflowOf(owner), GITHUB_SIGNATURE, signatureKey));

		WebhookRequests.assertNamesOnly(make, "signatureKey", "wrong-form");
		SignedWebhookRequests.assertShowsNoSignatureKey(make, signatureKey);
		assertThatNothingIsKept(secretsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "link-and-key", "link-only" })
	void makeGivesStatus400AndKeepsNothingWhenAnotherCallFormHasASignatureKey(String callForm) {
		LoggedInUser owner = aMember();
		String signatureKey = SignedWebhookRequests.aSignatureKey(40);
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = make(owner,
				SignedWebhookRequests.makeBodyWith(aWorkflowOf(owner), "\"callForm\": \"" + callForm
						+ "\", \"signature\": " + GITHUB_SIGNATURE + ", \"signatureKey\": \"" + signatureKey + "\""));

		assertThat(WebhookRequests.incorrectFieldsOf(make)).as("errors").containsExactly("signatureKey");
		SignedWebhookRequests.assertShowsNoSignatureKey(make, signatureKey);
		assertThatNothingIsKept(secretsBefore);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "view, FORBIDDEN, access-denied", "none, NOT_FOUND, workflow-not-found" })
	void makeKeepsNoWebhookAndNoSecretWhenTheSenderLosesEditAfterTheWriteOfTheSecret(String newLevel, HttpStatus status,
			String code) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		Set<String> secretsBefore = storage.secretIds();
		AtomicBoolean otherWrite = afterTheWriteOfTheSecret(() -> share(owner, workflow, editor, newLevel));

		MvcTestResult make = make(editor, SignedWebhookRequests.makeBody(workflow, GITHUB_SIGNATURE));

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(make, status, code);
		assertThat(documentsOf(WEBHOOKS)).as("the stored webhooks").isEmpty();
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/// The database can keep a document and still give an error. Without the secret, this webhook could accept no call.
	@Test
	void makeKeepsTheSecretThatTheStoredWebhookNamesWhenTheWriteOfTheWebhookEndsWithAnError() {
		LoggedInUser owner = aMember();
		String body = SignedWebhookRequests.makeBody(aWorkflowOf(owner), GITHUB_SIGNATURE);
		willAnswer(write -> {
			write.callRealMethod();
			throw new DataAccessResourceFailureException("The database gives no answer.");
		}).given(documents).insert(any(WebhookDocument.class));

		make(owner, body);

		assertThat(documentsOf(WEBHOOKS)).as("the stored webhooks").hasSize(1);
		Document webhook = documentsOf(WEBHOOKS).getFirst();
		assertThat(storage.secretIds()).as("the secrets of the tenant")
			.anyMatch(secretId -> StoredGlobalVariables.names(webhook, secretId));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"name\": \"Shop\"}", "{\"name\": \"Shop\", \"callForm\": \"signed\"}" })
	void changeOfTheNameKeepsTheSignatureAndTheSignatureKeyWhenTheWebhookIsSigned(String body) {
		LoggedInUser owner = aMember();
		SignedWebhook webhook = SignedWebhookRequests.make(mvc, owner.sessionJwt(), aWorkflowOf(owner));
		Map<String, @Nullable Object> expected = new HashMap<>(read(owner, webhook.key()));
		expected.put("name", "Shop");

		MvcTestResult change = WebhookRequests.change(mvc, owner.sessionJwt(), webhook.key(), body);

		assertThat(WebhookRequests.fieldsOf(change)).as("the response of the change").isEqualTo(expected);
		assertThat(read(owner, webhook.key())).as("the read after the change").isEqualTo(expected);
		assertKeepsTheSignatureKey(webhook);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "signatureKey", "signature" })
	void changeGivesStatus400AndChangesNothingWhenTheBodyHasASignatureKeyOrASignature(String field) {
		LoggedInUser owner = aMember();
		SignedWebhook webhook = SignedWebhookRequests.make(mvc, owner.sessionJwt(), aWorkflowOf(owner));
		Document storedBefore = stored(webhook.key());
		String value = field.equals("signature") ? SHOPIFY_SIGNATURE
				: "\"" + SignedWebhookRequests.aSignatureKey(40) + "\"";

		MvcTestResult change = WebhookRequests.change(mvc, owner.sessionJwt(), webhook.key(),
				"{\"name\": \"Shop\", \"" + field + "\": " + value + "}");

		WebhookRequests.assertNamesOnly(change, field, "unknown-field");
		assertThat(stored(webhook.key())).as("the stored webhook").isEqualTo(storedBefore);
		assertKeepsTheSignatureKey(webhook);
	}

	private void assertKeepsTheSignatureKey(SignedWebhook webhook) {
		Document stored = stored(webhook.key());
		List<String> named = storage.secretIds()
			.stream()
			.filter(secretId -> StoredGlobalVariables.names(stored, secretId))
			.toList();
		assertThat(named).as("the secrets that the stored webhook names").hasSize(1);
		assertThat(storage.plaintextOf(named.getFirst()).equals(webhook.signatureKey()))
			.as("the secret is the signature key of the make").isTrue();
	}

	private void assertThatNothingIsKept(Set<String> secretsBefore) {
		assertThat(documentsOf(WEBHOOKS)).as("the stored webhooks").isEmpty();
		assertThat(documentsOf(WEBHOOK_TENANTS)).as("the webhook keys of the installation").isEmpty();
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/// Runs the other request 1 time. It runs on another thread, so that the login of the make stays as it is.
	private AtomicBoolean afterTheWriteOfTheSecret(Runnable otherRequest) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(write -> {
			Object written = write.callRealMethod();
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(otherRequest).join();
			}
			return written;
		}).given(secrets).store(any(), any());
		return done;
	}

	private Map<String, @Nullable Object> readFormOf(String key, String workflow,
			Map<String, @Nullable Object> signature) {
		Map<String, @Nullable Object> readForm = new HashMap<>(Map.of("key", key, "workflow",
				Map.of("key", workflow, "name", "Sync tickets"), "name", WebhookCalls.NAME, "enabled", true, "callForm",
				SIGNED, "signature", signature, "parameters", List.of(), "callPath", "/api/webhooks/" + key + "/call",
				"access", "edit", "refused", WebhookRequests.noRefusedCall()));
		readForm.put("lastRun", null);
		return readForm;
	}

	private MvcTestResult make(LoggedInUser sender, String body) {
		return WebhookRequests.make(mvc, sender.sessionJwt(), body);
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, reader.sessionJwt(), key));
	}

	private Document stored(String key) {
		Document stored = mongo.getCollection(WEBHOOKS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored webhook").isNotNull();
		return stored;
	}

	private List<Document> documentsOf(String collection) {
		return mongo.getCollection(collection).find().into(new ArrayList<>());
	}

	private String aWorkflowOf(LoggedInUser owner) {
		String workflow = WorkflowFixture.withoutARequest().put("name", "Sync tickets").toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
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
