package io.opencelium.core.trigger.call;

import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SignedBody;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static io.opencelium.core.testsupport.SignedWebhookRequests.SHOPIFY_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// An unknown webhook gives the same 404, so most tests of a 404 first show that the webhook accepts a correct signature.
/// Without the print of a failed request: the body of a make has the signature key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(StepBeforeTheBody.class)
@ExtendWith(OutputCaptureExtension.class)
class WebhookSignedRefusalIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String HEX = SignedBody.HELLO.signature();

	private static final String BASE64 = SignedBody.HELLO_AS_BASE64;

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// Below the limit of a body: above it, core gives 413 without a read of the body.
	private static final int ANNOUNCED_BYTES = 1_000_000;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookSignedRefusalIntegrationTest.class, () -> dataDir);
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

	@Autowired
	StepBeforeTheBody body;

	private LoggedInUser owner;

	@BeforeEach
	void logInTheOwner() {
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@AfterEach
	void clearTheStep() {
		body.clear();
	}

	enum Sender {

		GITHUB(GITHUB_SIGNATURE, "X-Hub-Signature-256", "sha256=" + HEX),

		SHOPIFY(SHOPIFY_SIGNATURE, "X-Shopify-Hmac-Sha256", BASE64);

		private final String signature;

		private final String header;

		private final String ofHello;

		Sender(String signature, String header, String ofHello) {
			this.signature = signature;
			this.header = header;
			this.ofHello = ofHello;
		}

		Map<String, String> headersOfHello() {
			return Map.of(header, ofHello);
		}

	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void callGives404AndDoesNotCountWhenTheSignatureIsTheOneOfAnotherBody(Sender sender) throws Exception {
		String webhook = aWebhookThatAcceptsHello(sender);

		assertGivesTheResponseOfAnUnknownWebhookAndDoesNotCount(webhook, sender.headersOfHello(), SignedBody.JSON);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("incorrectHeaders")
	void callGives404AndDoesNotCountWhenTheHeaderDoesNotHaveTheSignatureOfTheBody(Sender sender, String name,
			Map<String, String> headers) throws Exception {
		String webhook = aWebhookThatAcceptsHello(sender);

		assertGivesTheResponseOfAnUnknownWebhookAndDoesNotCount(webhook, headers, SignedBody.HELLO);
	}

	static Stream<Arguments> incorrectHeaders() {
		String base64Of31Bytes = Base64.getEncoder().encodeToString(Arrays.copyOf(HexFormat.of().parseHex(HEX), 31));
		return Stream.of(arguments(Sender.GITHUB, "no header", Map.of()), ofGithub("an empty header", ""),
				ofGithub("only the prefix", "sha256="), ofGithub("no prefix", HEX),
				ofGithub("another prefix", "sha1=" + HEX),
				ofGithub("1 character less", "sha256=" + HEX.substring(0, 63)),
				ofGithub("1 byte less", "sha256=" + HEX.substring(0, 62)), ofGithub("1 byte more", "sha256=" + HEX + "00"),
				ofGithub("an incorrect character", "sha256=g" + HEX.substring(1)),
				ofGithub("base64 and not hex", "sha256=" + BASE64),
				ofGithub("another signature key", "sha256=" + SignedBody.HELLO_WITH_ANOTHER_SIGNATURE_KEY),
				arguments(Sender.GITHUB, "the correct header 2 times",
						Map.of("X-Hub-Signature-256", "sha256=" + HEX, "x-hub-signature-256", "sha256=" + HEX)),
				arguments(Sender.SHOPIFY, "no header", Map.of()), ofShopify("1 byte less", base64Of31Bytes),
				ofShopify("an incorrect character", "!" + BASE64.substring(1)), ofShopify("hex and not base64", HEX));
	}

	private static Arguments ofGithub(String name, String value) {
		return arguments(Sender.GITHUB, name, Map.of(Sender.GITHUB.header, value));
	}

	private static Arguments ofShopify(String name, String value) {
		return arguments(Sender.SHOPIFY, name, Map.of(Sender.SHOPIFY.header, value));
	}

	/// With this header, also an empty one, a call is a call with an access key.
	@ParameterizedTest(name = "the access key: \"{0}\"")
	@ValueSource(strings = { "", "text-of-an-access-key" })
	void callGives404AndDoesNotCountWhenACorrectSignatureComesWithAnIncorrectAccessKey(String accessKey)
			throws Exception {
		String webhook = aWebhookThatAcceptsHello(Sender.GITHUB);

		assertGivesTheResponseOfAnUnknownWebhookAndDoesNotCount(webhook,
				Map.of(Sender.GITHUB.header, Sender.GITHUB.ofHello, WebhookCalls.ACCESS_KEY_HEADER, accessKey),
				SignedBody.HELLO);
	}

	@Test
	void callGives404AndDoesNotCountWhenTheWebhookHasASignatureButNoSignatureKey() throws Exception {
		String linkOnly = WebhookRequests.keyOf(WebhookRequests.make(mvc, owner.sessionJwt(),
				SignedWebhookRequests.makeBodyWith(aWorkflow(),
						"\"callForm\": \"link-only\", \"signature\": " + GITHUB_SIGNATURE)));

		assertGivesTheResponseOfAnUnknownWebhookAndDoesNotCount(linkOnly, Sender.GITHUB.headersOfHello(),
				SignedBody.HELLO);
	}

	/// The call sends only the start of the body that it announces, so core cannot give a response after a read of the body.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "X-Other: 1", "X-Hub-Signature-256: sha256=g" })
	void callGives404WithoutTheRestOfTheBodyWhenTheHeaderHasNoSignature(String header) throws Exception {
		String webhook = aWebhookThatAcceptsHello(Sender.GITHUB);
		String request = "POST " + WebhookCalls.callPathOf(webhook) + " HTTP/1.1\r\nHost: localhost\r\n"
				+ "Content-Type: application/json\r\nContent-Length: " + ANNOUNCED_BYTES + "\r\n" + header + "\r\n\r\n"
				+ "x".repeat(1_024);

		try (Socket connection = new Socket(HttpCalls.SERVER_ADDRESS, port)) {
			connection.setSoTimeout((int) LONGEST_WAIT.toMillis());
			connection.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
			String statusLine = new String(connection.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);

			assertThat(statusLine).as("the start of the response").isEqualTo("HTTP/1.1 404");
		}
	}

	/// Core does not calculate the signature of such a body, so it does not know the sender.
	@ParameterizedTest(name = "{0}")
	@EnumSource(names = { "ONE_BYTE_ABOVE_ONE_MEGABYTE", "HELLO" })
	void callGives413AndDoesNotCountWhenTheBodyIsAboveItsLimit(SignedBody ofTheSignature) throws Exception {
		String webhook = aWebhook(Sender.GITHUB);
		long runsBefore = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().signed(webhook,
				Map.of(Sender.GITHUB.header, "sha256=" + ofTheSignature.signature()),
				SignedBody.ONE_BYTE_ABOVE_ONE_MEGABYTE);

		WebhookCalls.assertProblem(call, 413, "body-too-large");
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertThat(refusedOf(webhook)).isEqualTo(WebhookRequests.noRefusedCall());
	}

	@Test
	void callGives404AndCountsOnlyTheCorrectSignatureWhenTheWebhookIsOff() throws Exception {
		String webhook = aWebhookThatAcceptsHello(Sender.GITHUB);
		assertThat(switchOff(webhook)).as("the switch").hasStatusOk();

		assertCountsOnlyTheCorrectSignature(webhook, "webhook-off");
	}

	/// As after a change of the call form, which keeps the signature key.
	@Test
	void callGives404AndCountsOnlyTheCorrectSignatureWhenTheWebhookHasAnotherCallForm() throws Exception {
		String webhook = aWebhookThatAcceptsHello(Sender.GITHUB);
		assertThat(mongo.getCollection(WEBHOOKS)
			.updateOne(new Document("_id", webhook), new Document("$set", new Document("callForm", "link-only")))
			.getModifiedCount()).as("the changed webhooks").isEqualTo(1L);

		assertCountsOnlyTheCorrectSignature(webhook, "wrong-call-form");
	}

	private void assertCountsOnlyTheCorrectSignature(String webhook, String code) throws Exception {
		assertGivesTheResponseOfAnUnknownWebhookAndDoesNotCount(webhook, Sender.GITHUB.headersOfHello(), SignedBody.JSON);

		assertGivesTheResponseOfAnUnknownWebhook(webhook, Sender.GITHUB.headersOfHello(), SignedBody.HELLO);
		assertCounted1Call(webhook, code);
	}

	/// A caller can hold back its body, and in the meantime the webhook can go off.
	@Test
	void callGives404AndCounts1TimeWhenTheWebhookGoesOffBeforeTheBody() throws Exception {
		String webhook = aWebhookThatAcceptsHello(Sender.GITHUB);
		AtomicReference<MvcTestResult> switchedOff = new AtomicReference<>();
		body.set(() -> switchedOff.set(switchOff(webhook)));

		HttpResponse<String> call = calls().signed(webhook, Sender.GITHUB.headersOfHello(), SignedBody.HELLO);

		assertThat(body.isWaiting()).as("the switch still waits for a read of the body").isFalse();
		assertThat(switchedOff.get()).as("the switch before the body").hasStatusOk();
		WebhookCalls.assertNotFound(call);
		assertCounted1Call(webhook, "webhook-off");
	}

	@Test
	void callGives400AndCountsWhenTheSignedBodyDoesNotHaveAnExpectedParameter() throws Exception {
		String webhook = WebhookRequests.keyOf(WebhookRequests.make(mvc, owner.sessionJwt(),
				SignedWebhookRequests.makeBodyWith(aWorkflow(), "\"callForm\": \"signed\", \"signature\": " + GITHUB_SIGNATURE
						+ ", \"signatureKey\": \"" + SignedBody.SIGNATURE_KEY + "\", \"parameters\": "
						+ "[ { \"in\": \"body\", \"path\": \"$.issue.id\", \"type\": \"number\", \"required\": true } ]")));
		long runsBefore = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().signed(webhook,
				Map.of(Sender.GITHUB.header, "sha256=" + SignedBody.JSON.signature()), SignedBody.JSON);

		assertThat(WebhookCalls.incorrectParametersOf(call)).containsExactly("body.$.issue.id");
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertCounted1Call(webhook, "parameters-incorrect");
	}

	/// The delete removes the webhook before its secret, so a call can have a webhook whose secret is gone.
	@Test
	void callGives404AndStartsNoRunWhenTheWebhookIsDeletedBeforeTheReadOfItsSignatureKey() throws Exception {
		String webhook = aWebhookThatAcceptsHello(Sender.GITHUB);
		AtomicReference<MvcTestResult> deleted = new AtomicReference<>();
		AtomicBoolean deletedBeforeTheRead = OtherWrite.beforeTheReadOfTheSecret(secrets, secretIdOf(webhook),
				() -> deleted.set(WebhookRequests.delete(mvc, owner.sessionJwt(), webhook)));

		assertGivesTheResponseOfAnUnknownWebhook(webhook, Sender.GITHUB.headersOfHello(), SignedBody.HELLO);

		assertThat(deletedBeforeTheRead).as("the delete came before the read of the signature key").isTrue();
		assertThat(deleted.get()).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
	}

	/// This error must not look like an incorrect signature: nobody would then find the damaged secret.
	@Test
	void callGives500AndWrites1LineAndDoesNotCountWhenTheSignatureKeyDoesNotDecrypt(CapturedOutput output)
			throws Exception {
		String webhook = aWebhookThatAcceptsHello(Sender.GITHUB);
		String secretId = secretIdOf(webhook);
		StoredConnectors.damageSecret(mongo, secretId);
		long runsBefore = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().signed(webhook, Sender.GITHUB.headersOfHello(), SignedBody.HELLO);

		WebhookCalls.assertProblem(call, 500, "start-failed");
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertThat(refusedOf(webhook)).isEqualTo(WebhookRequests.noRefusedCall());
		assertThat(output.getAll().lines().filter(line -> line.contains("A call of the webhook " + webhook + " failed")))
			.as("the log lines about the failed call")
			.hasSize(1);
		assertThat(output.getAll()).as("the output").doesNotContain(secretId, SignedBody.SIGNATURE_KEY, HEX);
	}

	private String secretIdOf(String webhook) {
		Document stored = mongo.getCollection(WEBHOOKS).find(new Document("_id", webhook)).first();
		assertThat(stored).as("the stored webhook").isNotNull().containsKey("signatureKeyId");
		return stored.getString("signatureKeyId");
	}

	private void assertGivesTheResponseOfAnUnknownWebhookAndDoesNotCount(String webhook, Map<String, String> headers,
			SignedBody body) throws Exception {
		Object refusedBefore = refusedOf(webhook);

		assertGivesTheResponseOfAnUnknownWebhook(webhook, headers, body);

		assertThat(refusedOf(webhook)).as("the refused calls").isEqualTo(refusedBefore)
			.isEqualTo(WebhookRequests.noRefusedCall());
	}

	/// A difference would tell an unknown caller that the webhook exists.
	private void assertGivesTheResponseOfAnUnknownWebhook(String webhook, Map<String, String> headers, SignedBody body)
			throws Exception {
		long runsBefore = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().signed(webhook, headers, body);
		HttpResponse<String> ofAnUnknownWebhook = calls().signed("no-webhook-" + UUID.randomUUID(), headers, body);

		WebhookCalls.assertNotFound(call);
		assertThat(WebhookCalls.answerOf(call)).as("the answer").isEqualTo(WebhookCalls.answerOf(ofAnUnknownWebhook));
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
	}

	private void assertCounted1Call(String webhook, String code) {
		assertThat(refusedOf(webhook)).asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsEntry("count", 1)
			.containsEntry("code", code);
	}

	private @Nullable Object refusedOf(String webhook) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), webhook)).get("refused");
	}

	private MvcTestResult switchOff(String webhook) {
		return WebhookRequests.change(mvc, owner.sessionJwt(), webhook, "{\"enabled\": false}");
	}

	private String aWebhookThatAcceptsHello(Sender sender) throws Exception {
		String webhook = aWebhook(sender);
		WebhookCalls.assertStartedARun(mvc, calls().signed(webhook, sender.headersOfHello(), SignedBody.HELLO));
		return webhook;
	}

	private String aWebhook(Sender sender) {
		return SignedWebhookRequests
			.make(mvc, owner.sessionJwt(), aWorkflow(), sender.signature, SignedBody.SIGNATURE_KEY)
			.key();
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private String aWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID()).toString()));
	}

}
