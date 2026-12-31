package io.opencelium.core.trigger.webhook;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.assertj.core.api.InstanceOfAssertFactories;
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
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SignedBody;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static io.opencelium.core.testsupport.SignedWebhookRequests.SHOPIFY_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// Without the print of a failed request: the body of a response has a key. For the same reason, an assertion about a
/// key compares inside and shows no value.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookSignedChangeIntegrationTest {

	private static final String LINK_ONLY = "link-only";

	private static final String SIGNED = "signed";

	private static final Map<String, Object> SIGNATURE_OF_GITHUB = Map.of("header", "X-Hub-Signature-256", "prefix",
			"sha256=", "encoding", "hex");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookSignedChangeIntegrationTest.class, () -> dataDir);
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
	SecretProvider secrets;

	private StoredSignatureKeys stored;

	private LoggedInUser owner;

	@BeforeEach
	void removeEachWebhookAndLogInTheOwner() {
		stored = StoredSignatureKeys.startEmpty(mongo, tenantRunner, secrets);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "link-only", "link-and-key" })
	void signedCallStartsARunWithTheSameSignatureKeyWhenTheCallFormChangesFromSignedAndBack(String callForm)
			throws Exception {
		String webhook = aSignedWebhook();
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook, SignedBody.HELLO.signature()));

		assertThat(change(webhook, toCallForm(callForm))).as("the change from signed").hasStatusOk();
		MvcTestResult back = change(webhook, toCallForm(SIGNED));

		SignedWebhookRequests.assertHasNoFieldForAKey(back);
		assertThat(WorkflowRequests.fieldsOf(back)).as("the response of the change back").containsEntry("callForm", SIGNED)
			.containsEntry("signature", SIGNATURE_OF_GITHUB);
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook, SignedBody.HELLO.signature()));
		stored.assertTheOnlySecretIs(webhook, SignedBody.SIGNATURE_KEY);
	}

	/// An HTTP client or a proxy can keep a copy of the response.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "link-only", "link-and-key" })
	void changeShowsAnAccessKey1TimeAndNoReadShowsItWhenASignedWebhookWithoutOneChangesItsCallForm(String callForm)
			throws Exception {
		String webhook = aSignedWebhook();
		Map<String, @Nullable Object> expected = new HashMap<>(read(webhook));
		expected.put("name", "Shop");
		expected.put("callForm", callForm);

		MvcTestResult change = change(webhook, "{\"name\": \"Shop\", \"callForm\": \"" + callForm + "\"}");

		String accessKey = WebhookRequests.newAccessKeyOf(change);
		assertShows1TimeWithNoStore(change, accessKey);
		assertThat(WebhookRequests.withoutTheAccessKey(change)).as("the other fields of the response").isEqualTo(expected);
		assertThat(read(webhook)).as("the read after the change").isEqualTo(expected);
		WebhookCalls.assertStartedARun(mvc, call(new Webhook(webhook, accessKey), callForm.equals(LINK_ONLY)));
		stored.assertTheOnlySecretIs(webhook, SignedBody.SIGNATURE_KEY);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "link-only", "link-and-key" })
	void signedCallGives404AndCountsAWrongCallFormWhenTheWebhookChangedFromSigned(String callForm) throws Exception {
		String webhook = aSignedWebhook();
		assertThat(change(webhook, toCallForm(callForm))).as("the change from signed").hasStatusOk();
		long runsBefore = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().helloFromGithub(webhook, SignedBody.HELLO.signature());

		assertRefusedForItsCallForm(call, webhook, runsBefore);
	}

	/// Only the call form stops this call, because the access key is correct.
	@ParameterizedTest(name = "{0}, in the link: {1}")
	@CsvSource({ "link-only, false", "link-only, true", "link-and-key, false" })
	void callGives404AndCountsAWrongCallFormWhenASignedWebhookGetsItsAccessKeyFromBeforeTheChange(String callForm,
			boolean inTheLink) throws Exception {
		Webhook webhook = aWebhook(callForm);
		assertThat(change(webhook.key(), toSignedWith(GITHUB_SIGNATURE))).as("the change to signed").hasStatusOk();
		long runsBefore = StoredRuns.count(mongo);

		HttpResponse<String> call = call(webhook, inTheLink);

		assertRefusedForItsCallForm(call, webhook.key(), runsBefore);
	}

	private void assertRefusedForItsCallForm(HttpResponse<String> call, String webhook, long runsBefore) {
		WebhookCalls.assertNotFound(call);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertThat(read(webhook)).extractingByKey("refused", InstanceOfAssertFactories.MAP)
			.containsEntry("count", 1)
			.containsEntry("code", "wrong-call-form");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "link-only", "link-and-key" })
	void callStartsARunWithTheSameAccessKeyWhenTheCallFormChangesToSignedAndBack(String callForm) throws Exception {
		Webhook webhook = aWebhook(callForm);

		assertThat(change(webhook.key(), toSignedWith(GITHUB_SIGNATURE))).as("the change to signed").hasStatusOk();
		MvcTestResult back = change(webhook.key(), toCallForm(callForm));

		SignedWebhookRequests.assertHasNoFieldForAKey(back);
		WebhookCalls.assertStartedARun(mvc, call(webhook, callForm.equals(LINK_ONLY)));
	}

	/// 32 bytes have 43 characters in the form of Base64 for a URL.
	@ParameterizedTest(name = "{0}, the webhook has the signature before: {1}")
	@CsvSource({ "link-only, false", "link-only, true", "link-and-key, false" })
	void changeShowsASignatureKey1TimeAndNoReadShowsItWhenAWebhookWithoutOneChangesToSigned(String callForm,
			boolean hasTheSignature) throws Exception {
		String webhook = hasTheSignature ? aWebhookWithASignature(callForm) : aWebhook(callForm).key();
		Map<String, @Nullable Object> expected = new HashMap<>(read(webhook));
		expected.put("callForm", SIGNED);
		expected.put("signature", SIGNATURE_OF_GITHUB);
		Object hashBefore = stored.webhook(webhook).get("accessKeyHash");

		MvcTestResult change = change(webhook,
				hasTheSignature ? toCallForm(SIGNED) : toSignedWith(GITHUB_SIGNATURE));

		String signatureKey = SignedWebhookRequests.newSignatureKeyOf(change);
		assertThat(signatureKey.matches("[A-Za-z0-9_-]{43}")).as("the signature key has the form").isTrue();
		assertShows1TimeWithNoStore(change, signatureKey);
		assertThat(SignedWebhookRequests.withoutTheSignatureKey(change)).as("the other fields of the response")
			.isEqualTo(expected);
		assertThat(read(webhook)).as("the read after the change").isEqualTo(expected);
		stored.assertTheOnlySecretIs(webhook, signatureKey);
		assertThat(stored.webhook(webhook)).as("the stored webhook").containsEntry("accessKeyHash", hashBefore);
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook,
				SignedWebhookRequests.calculatedSignatureOf(signatureKey, SignedBody.HELLO.bytes())));
	}

	private static void assertShows1TimeWithNoStore(MvcTestResult change, String key) {
		assertThat(Pattern.compile(key, Pattern.LITERAL).matcher(LoginRequests.bodyOf(change)).results().count())
			.as("the number of the new keys in the response").isEqualTo(1L);
		assertThat(change.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).as("the header Cache-Control")
			.singleElement()
			.isEqualTo("no-store");
	}

	@ParameterizedTest(name = "{0}, the webhook has a signature key: {1}, {2}")
	@CsvSource(delimiter = '|', textBlock = """
			link-only    | false | "callForm": "signed"
			link-and-key | false | "callForm": "signed"
			link-only    | false | "callForm": "signed", "signature": null
			link-only    | true  | "callForm": "signed"
			""")
	void changeGivesStatus400AndMakesNoKeyWhenAWebhookWithoutASignatureChangesToSigned(String callForm,
			boolean hasASignatureKey, String fields) {
		String webhook = aWebhook(callForm).key();
		if (hasASignatureKey) {
			assertThat(SignedWebhookRequests.replaceTheSignatureKey(mvc, owner.sessionJwt(), webhook))
				.as("the request for a signature key").hasStatusOk();
		}

		assertGivesStatus400AndChangesNothing(webhook, fields, "signature", "missing-field");
	}

	@ParameterizedTest(name = "{0}, {1}")
	@MethodSource("incorrectSignaturesAndASignatureKey")
	void changeGivesStatus400AndMakesNoKeyWhenTheSignatureIsIncorrectOrTheBodyHasASignatureKey(String callForm,
			String name, String fields, String field, String problem) {
		String webhook = callForm.equals(SIGNED) ? aSignedWebhook() : aWebhook(callForm).key();

		assertGivesStatus400AndChangesNothing(webhook, fields, field, problem);
	}

	static Stream<Arguments> incorrectSignaturesAndASignatureKey() {
		String withTheHeaderOfTheAccessKey = "\"signature\": { \"header\": \"x-webhook-access-key\", \"encoding\": \"hex\" }";
		return Stream.of(
				arguments(SIGNED, "the header of the access key", withTheHeaderOfTheAccessKey, "signature.header",
						"wrong-form"),
				arguments(SIGNED, "a text and not an object", "\"signature\": \"X-Hub-Signature-256\"", "signature",
						"wrong-type"),
				arguments(LINK_ONLY, "the header of the access key", "\"callForm\": \"signed\", " + withTheHeaderOfTheAccessKey,
						"signature.header", "wrong-form"),
				arguments(LINK_ONLY, "a signature key",
						"\"callForm\": \"signed\", \"signature\": " + GITHUB_SIGNATURE + ", \"signatureKey\": \""
								+ SignedWebhookRequests.aSignatureKey(40) + "\"",
						"signatureKey", "unknown-field"));
	}

	private void assertGivesStatus400AndChangesNothing(String webhook, String fields, String field, String problem) {
		List<Document> webhooksBefore = stored.webhooks();
		Set<String> secretsBefore = stored.secretIds();

		MvcTestResult change = change(webhook, "{\"name\": \"Shop\", " + fields + "}");

		WebhookRequests.assertNamesOnly(change, field, problem);
		assertThat(stored.webhooks()).as("the stored webhooks").isEqualTo(webhooksBefore);
		assertThat(stored.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/// The new signature has no prefix, so a prefix that stays from the old one would refuse each call.
	@Test
	void changeOfTheSignatureAppliesToTheNextCallAndKeepsTheSignatureKeyWhenTheWebhookIsSigned() throws Exception {
		String webhook = aSignedWebhook();
		Map<String, @Nullable Object> ofShopify = new HashMap<>(
				Map.of("header", "X-Shopify-Hmac-Sha256", "encoding", "base64"));
		ofShopify.put("prefix", null);

		MvcTestResult change = change(webhook, "{\"signature\": " + SHOPIFY_SIGNATURE + "}");

		SignedWebhookRequests.assertHasNoFieldForAKey(change);
		assertThat(WorkflowRequests.fieldsOf(change)).as("the response of the change").isEqualTo(read(webhook))
			.containsEntry("signature", ofShopify);
		WebhookCalls.assertNotFound(calls().helloFromGithub(webhook, SignedBody.HELLO.signature()));
		WebhookCalls.assertStartedARun(mvc, calls().signed(webhook,
				Map.of("X-Shopify-Hmac-Sha256", SignedBody.HELLO_AS_BASE64), SignedBody.HELLO));
		stored.assertTheOnlySecretIs(webhook, SignedBody.SIGNATURE_KEY);
	}

	@Test
	void changeKeepsTheSignatureAndItsSignedCallsWhenTheSignatureOfTheBodyIsNull() throws Exception {
		String webhook = aSignedWebhook();
		Map<String, @Nullable Object> before = read(webhook);
		List<Document> webhooksBefore = stored.webhooks();

		MvcTestResult change = change(webhook, "{\"signature\": null}");

		assertThat(WebhookRequests.fieldsOf(change)).as("the response of the change").isEqualTo(before)
			.containsEntry("signature", SIGNATURE_OF_GITHUB);
		assertThat(stored.webhooks()).as("the stored webhooks").isEqualTo(webhooksBefore);
		stored.assertTheOnlySecretIs(webhook, SignedBody.SIGNATURE_KEY);
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook, SignedBody.HELLO.signature()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "link-only", "link-and-key" })
	void changeKeepsTheSignatureAndMakesNoKeyWhenTheCallFormIsNotSigned(String callForm) {
		String webhook = aWebhook(callForm).key();
		Map<String, @Nullable Object> expected = new HashMap<>(read(webhook));
		expected.put("signature", SIGNATURE_OF_GITHUB);

		MvcTestResult change = change(webhook, "{\"signature\": " + GITHUB_SIGNATURE + "}");

		SignedWebhookRequests.assertHasNoFieldForAKey(change);
		assertThat(WorkflowRequests.fieldsOf(change)).as("the response of the change").isEqualTo(expected);
		assertThat(read(webhook)).as("the read after the change").isEqualTo(expected);
		assertThat(stored.secretIds()).as("the secrets of the tenant").isEmpty();
	}

	private static String toCallForm(String callForm) {
		return "{\"callForm\": \"" + callForm + "\"}";
	}

	private static String toSignedWith(String signature) {
		return "{\"callForm\": \"signed\", \"signature\": " + signature + "}";
	}

	private MvcTestResult change(String webhook, String json) {
		return WebhookRequests.change(mvc, owner.sessionJwt(), webhook, json);
	}

	private HttpResponse<String> call(Webhook webhook, boolean inTheLink) throws Exception {
		return inTheLink ? calls().withTheLink("GET", webhook) : calls().withTheHeader(webhook);
	}

	private Map<String, @Nullable Object> read(String webhook) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), webhook));
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private String aSignedWebhook() {
		return SignedWebhookRequests
			.make(mvc, owner.sessionJwt(), aWorkflow(), GITHUB_SIGNATURE, SignedBody.SIGNATURE_KEY)
			.key();
	}

	private Webhook aWebhook(String callForm) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflow(), callForm);
	}

	private String aWebhookWithASignature(String callForm) {
		return WebhookRequests.keyOf(WebhookRequests.make(mvc, owner.sessionJwt(), SignedWebhookRequests.makeBodyWith(
				aWorkflow(), "\"callForm\": \"" + callForm + "\", \"signature\": " + GITHUB_SIGNATURE)));
	}

	private String aWorkflow() {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

}
