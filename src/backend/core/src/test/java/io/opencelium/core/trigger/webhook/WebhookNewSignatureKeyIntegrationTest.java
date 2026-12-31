package io.opencelium.core.trigger.webhook;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SignedBody;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

/// Without the print of a failed request: the body of a response has the signature key. For the same reason, an
/// assertion about the signature key compares inside and shows no value.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
class WebhookNewSignatureKeyIntegrationTest {

	private static final String TO_SIGNED = "{\"callForm\": \"signed\", \"signature\": " + GITHUB_SIGNATURE + "}";

	private static final int LIMIT_BYTES = 65_536;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookNewSignatureKeyIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@MockitoSpyBean
	SecretProvider secrets;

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

	private StoredSignatureKeys stored;

	private LoggedInUser owner;

	@BeforeEach
	void removeEachWebhookAndLogInTheOwner() {
		stored = StoredSignatureKeys.startEmpty(mongo, tenantRunner, secrets);
		owner = aMember();
	}

	@ParameterizedTest(name = "the body has the signature key: {0}")
	@ValueSource(booleans = { true, false })
	void callGives404WithTheOldSignatureKeyAndStartsARunWithTheNewOneWhenAnEditorReplacedTheSignatureKey(boolean typed)
			throws Exception {
		LoggedInUser editor = aMember();
		String workflow = aWorkflow();
		share(workflow, editor, "edit");
		String webhook = aSignedWebhook(workflow);
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook, SignedBody.HELLO.signature()));

		String newSignature = signatureOfHelloWithANewSignatureKey(editor, webhook, typed);

		WebhookCalls.assertNotFound(calls().helloFromGithub(webhook, SignedBody.HELLO.signature()));
		assertThat(read(webhook)).as("the read after the call with the old signature key")
			.containsEntry("refused", WebhookRequests.noRefusedCall());
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook, newSignature));
	}

	/// The other system can have its signature key before the change, so no signed call gets 404 after it.
	@ParameterizedTest(name = "{0}, the body has the signature key: {1}")
	@CsvSource({ "link-only, true", "link-only, false", "link-and-key, true" })
	void callStartsARunWithTheSignatureKeyFromBeforeTheChangeWhenTheWebhookChangesToSigned(String callForm,
			boolean typed) throws Exception {
		String webhook = WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflow(), callForm).key();
		String signature = signatureOfHelloWithANewSignatureKey(owner, webhook, typed);

		MvcTestResult change = WebhookRequests.change(mvc, owner.sessionJwt(), webhook, TO_SIGNED);

		SignedWebhookRequests.assertHasNoFieldForAKey(change);
		WebhookCalls.assertStartedARun(mvc, calls().helloFromGithub(webhook, signature));
	}

	/// 32 bytes have 43 characters in the form of Base64 for a URL. An HTTP client or a proxy can keep a copy of the
	/// response.
	@ParameterizedTest(name = "the body: {0}")
	@NullSource
	@ValueSource(strings = { "", "{}", "{\"signatureKey\": null}" })
	void replaceShowsTheNewSignatureKey1TimeAndNoReadShowsItWhenTheRequestHasNone(@Nullable String body) {
		String webhook = aSignedWebhook(aWorkflow());

		MvcTestResult replacement = body == null
				? SignedWebhookRequests.replaceTheSignatureKey(mvc, owner.sessionJwt(), webhook)
				: SignedWebhookRequests.replaceTheSignatureKey(mvc, owner.sessionJwt(), webhook, MediaType.APPLICATION_JSON,
						body);

		String signatureKey = SignedWebhookRequests.newSignatureKeyOf(replacement);
		assertThat(signatureKey.matches("[A-Za-z0-9_-]{43}")).as("the signature key has the form").isTrue();
		assertThat(Pattern.compile(signatureKey, Pattern.LITERAL)
			.matcher(LoginRequests.bodyOf(replacement))
			.results()
			.count()).as("the number of the signature keys in the response").isEqualTo(1L);
		assertThat(replacement.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).as("the header Cache-Control")
			.singleElement()
			.isEqualTo("no-store");
		assertThat(SignedWebhookRequests.withoutTheSignatureKey(replacement)).as("the other fields of the response")
			.isEqualTo(read(webhook));
		assertNoReadShows(signatureKey, webhook);
	}

	@ParameterizedTest(name = "{0} characters")
	@ValueSource(ints = { 16, 256 })
	void replaceAndTheReadsDoNotShowTheSignatureKeyWhenTheBodyHasOne(int characters) {
		String webhook = aSignedWebhook(aWorkflow());
		String signatureKey = SignedWebhookRequests.aSignatureKey(characters);

		MvcTestResult replacement = replace(owner, webhook, signatureKey);

		SignedWebhookRequests.assertHasNoFieldForAKey(replacement);
		SignedWebhookRequests.assertShowsNoSignatureKey(replacement, signatureKey);
		assertThat(WorkflowRequests.fieldsOf(replacement)).as("the fields of the response").isEqualTo(read(webhook));
		assertNoReadShows(signatureKey, webhook);
		stored.assertTheOnlySecretIs(webhook, signatureKey);
	}

	private void assertNoReadShows(String signatureKey, String webhook) {
		MvcTestResult read = WebhookRequests.read(mvc, owner.sessionJwt(), webhook);
		MvcTestResult list = WebhookRequests.list(mvc, owner.sessionJwt());
		assertThat(WebhookRequests.entriesOf(list)).as("the list").containsExactly(WebhookRequests.fieldsOf(read));
		SignedWebhookRequests.assertShowsNoSignatureKey(read, signatureKey);
		SignedWebhookRequests.assertShowsNoSignatureKey(list, signatureKey);
	}

	@ParameterizedTest(name = "{0}, enabled: {1}")
	@CsvSource({ "signed, true", "signed, false", "link-only, true", "link-and-key, false" })
	void replaceKeepsOnlyTheLastSignatureKeyAndNoOtherChangeWhen2RequestsComeInSequence(String callForm,
			boolean enabled) {
		String webhook = WebhookRequests.keyOf(WebhookRequests.make(mvc, owner.sessionJwt(),
				SignedWebhookRequests.makeBodyWith(aWorkflow(), "\"callForm\": \"" + callForm + "\", \"enabled\": " + enabled
						+ ", \"signature\": " + GITHUB_SIGNATURE)));
		Map<String, @Nullable Object> readBefore = read(webhook);
		Document storedBefore = withoutTheSecretId(stored.webhook(webhook));

		String first = SignedWebhookRequests
			.newSignatureKeyOf(SignedWebhookRequests.replaceTheSignatureKey(mvc, owner.sessionJwt(), webhook));
		stored.assertTheOnlySecretIs(webhook, first);
		MvcTestResult second = replace(owner, webhook, SignedBody.SIGNATURE_KEY_WITH_UMLAUTS);

		assertThat(second).as("the second request").hasStatusOk();
		stored.assertTheOnlySecretIs(webhook, SignedBody.SIGNATURE_KEY_WITH_UMLAUTS);
		stored.assertIsInNoDocument(first);
		stored.assertIsInNoDocument(SignedBody.SIGNATURE_KEY_WITH_UMLAUTS);
		assertThat(withoutTheSecretId(stored.webhook(webhook))).as("the other stored fields").isEqualTo(storedBefore);
		assertThat(read(webhook)).as("the read").isEqualTo(readBefore)
			.containsEntry("callForm", callForm)
			.containsEntry("enabled", enabled);
	}

	private static Document withoutTheSecretId(Document webhook) {
		Document others = new Document(webhook);
		others.remove("signatureKeyId");
		return others;
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectFields")
	void replaceGivesStatus400AndKeepsTheOldSignatureKeyWhenAFieldIsIncorrect(String name, String fields, String field,
			String problem) {
		String webhook = aSignedWebhook(aWorkflow());
		List<Document> webhooksBefore = stored.webhooks();

		MvcTestResult replacement = send(webhook, MediaType.APPLICATION_JSON, "{" + fields + "}");

		WebhookRequests.assertNamesOnly(replacement, field, problem);
		assertKeepsTheOldSignatureKey(webhook, webhooksBefore);
	}

	static Stream<Arguments> incorrectFields() {
		return Stream.of(arguments("15 characters", signatureKeyField(SignedWebhookRequests.aSignatureKey(15)),
				"signatureKey", "wrong-form"),
				arguments("257 characters", signatureKeyField(SignedWebhookRequests.aSignatureKey(257)), "signatureKey",
						"wrong-form"),
				arguments("a control character", signatureKeyField(SignedWebhookRequests.aSignatureKey(40) + "\\n"),
						"signatureKey", "wrong-form"),
				arguments("a half of a surrogate pair",
						signatureKeyField(SignedWebhookRequests.aSignatureKey(40) + "\\uD83D"), "signatureKey", "wrong-form"),
				arguments("a number", "\"signatureKey\": 1234567890123456", "signatureKey", "wrong-type"),
				arguments("a field of the change", "\"callForm\": \"signed\"", "callForm", "unknown-field"));
	}

	private static String signatureKeyField(String signatureKey) {
		return "\"signatureKey\": \"" + signatureKey + "\"";
	}

	/// Without the error, core would make a signature key, and the sender would think that core has the one of the body.
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatCoreDoesNotAccept")
	void replaceGivesAnErrorAndKeepsTheOldSignatureKeyWhenCoreDoesNotAcceptTheBody(String name, MediaType mediaType,
			String body, HttpStatus status, String code) {
		String webhook = aSignedWebhook(aWorkflow());
		List<Document> webhooksBefore = stored.webhooks();

		MvcTestResult replacement = send(webhook, mediaType, body);

		LoginRequests.assertProblem(replacement, status, code);
		assertKeepsTheOldSignatureKey(webhook, webhooksBefore);
	}

	static Stream<Arguments> bodiesThatCoreDoesNotAccept() {
		String field = signatureKeyField(SignedWebhookRequests.aSignatureKey(40));
		return Stream.of(
				arguments("an array", MediaType.APPLICATION_JSON, "[]", HttpStatus.BAD_REQUEST, "invalid-webhook-body"),
				arguments("the same field 2 times", MediaType.APPLICATION_JSON, "{" + field + ", " + field + "}",
						HttpStatus.BAD_REQUEST, "invalid-webhook-body"),
				arguments("more than 64 KB", MediaType.APPLICATION_JSON, "{}" + " ".repeat(LIMIT_BYTES - 1),
						HttpStatus.CONTENT_TOO_LARGE, "body-too-large"),
				arguments("a text", MediaType.TEXT_PLAIN, "{" + field + "}", HttpStatus.UNSUPPORTED_MEDIA_TYPE,
						"unsupported-media-type"));
	}

	/// `curl -d` sends this media type. A filter that reads the form first leaves an empty body for the endpoint, and core
	/// would then replace the old signature key with one that it made.
	@Test
	void replaceGivesStatus415AndKeepsTheOldSignatureKeyWhenTheWebServerGetsAForm() throws Exception {
		String webhook = aSignedWebhook(aWorkflow());
		List<Document> webhooksBefore = stored.webhooks();

		HttpResponse<String> replacement = calls().send("POST", WebhookRequests.PATH + "/" + webhook + "/signature-key",
				Map.of(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt(), HttpHeaders.CONTENT_TYPE,
						MediaType.APPLICATION_FORM_URLENCODED_VALUE),
				"{" + signatureKeyField(SignedWebhookRequests.aSignatureKey(40)) + "}");

		WebhookCalls.assertProblem(replacement, 415, "unsupported-media-type");
		assertKeepsTheOldSignatureKey(webhook, webhooksBefore);
	}

	private void assertKeepsTheOldSignatureKey(String webhook, List<Document> webhooksBefore) {
		assertThat(stored.webhooks()).as("the stored webhooks").isEqualTo(webhooksBefore);
		stored.assertTheOnlySecretIs(webhook, SignedBody.SIGNATURE_KEY);
	}

	/// The access comes before the field, so an incorrect signature key must not show that the webhook exists.
	@ParameterizedTest(name = "{0}, {1} characters")
	@CsvSource({ "view, 40, FORBIDDEN, access-denied", "view, 15, FORBIDDEN, access-denied",
			"none, 40, NOT_FOUND, webhook-not-found", "none, 15, NOT_FOUND, webhook-not-found" })
	void replaceGivesTheErrorOfTheAccessAndKeepsNoNewSecretWhenTheSenderHasNoEdit(String level, int characters,
			HttpStatus status, String code) {
		LoggedInUser reader = aMember();
		String workflow = aWorkflow();
		share(workflow, reader, level);
		String webhook = aSignedWebhook(workflow);
		List<Document> webhooksBefore = stored.webhooks();

		MvcTestResult replacement = replace(reader, webhook, SignedWebhookRequests.aSignatureKey(characters));

		LoginRequests.assertProblem(replacement, status, code);
		assertKeepsTheOldSignatureKey(webhook, webhooksBefore);
	}

	/// The text of an exception can hold the secret ID, as the text of this one does.
	@Test
	void replaceShowsTheNewSignatureKeyAndWrites1WarningWithoutTheSecretIdWhenTheDeleteOfTheOldSecretFails(
			CapturedOutput output) {
		String webhook = aSignedWebhook(aWorkflow());
		String oldSecret = stored.secretIdOf(webhook);
		willAnswer(delete -> {
			SecretReference reference = delete.getArgument(0);
			throw new DataAccessResourceFailureException("No answer to the delete of " + reference.id() + ".");
		}).given(secrets).delete(any());
		int before = output.getAll().length();

		MvcTestResult replacement = SignedWebhookRequests.replaceTheSignatureKey(mvc, owner.sessionJwt(), webhook);

		SignedWebhookRequests.newSignatureKeyOf(replacement);
		String newSecret = stored.secretIdOf(webhook);
		assertThat(newSecret).as("the secret that the webhook names").isNotEqualTo(oldSecret);
		String written = output.getAll().substring(before);
		assertThat(written.lines().filter(line -> line.contains(" WARN ") && line.contains(webhook)))
			.as("the warnings with the webhook key").hasSize(1);
		assertThat(written).as("the log of the request").doesNotContain(oldSecret, newSecret);
	}

	private String signatureOfHelloWithANewSignatureKey(LoggedInUser sender, String webhook, boolean typed)
			throws Exception {
		if (typed) {
			assertThat(replace(sender, webhook, SignedBody.ANOTHER_SIGNATURE_KEY)).as("the request for a new signature key")
				.hasStatusOk();
			return SignedBody.HELLO_WITH_ANOTHER_SIGNATURE_KEY;
		}
		String made = SignedWebhookRequests
			.newSignatureKeyOf(SignedWebhookRequests.replaceTheSignatureKey(mvc, sender.sessionJwt(), webhook));
		return SignedWebhookRequests.calculatedSignatureOf(made, SignedBody.HELLO.bytes());
	}

	private MvcTestResult replace(LoggedInUser sender, String webhook, String signatureKey) {
		return SignedWebhookRequests.replaceTheSignatureKey(mvc, sender.sessionJwt(), webhook, signatureKey);
	}

	private MvcTestResult send(String webhook, MediaType mediaType, String body) {
		return SignedWebhookRequests.replaceTheSignatureKey(mvc, owner.sessionJwt(), webhook, mediaType, body);
	}

	private Map<String, @Nullable Object> read(String webhook) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), webhook));
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private String aSignedWebhook(String workflow) {
		return SignedWebhookRequests
			.make(mvc, owner.sessionJwt(), workflow, GITHUB_SIGNATURE, SignedBody.SIGNATURE_KEY)
			.key();
	}

	private String aWorkflow() {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

	private void share(String workflow, LoggedInUser user, String level) {
		String entry = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, entry)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
