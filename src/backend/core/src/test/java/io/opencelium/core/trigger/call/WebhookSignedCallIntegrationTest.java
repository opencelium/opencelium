package io.opencelium.core.trigger.call;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.SignedWebhookRequests.SignedWebhook;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SignedBody;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static io.opencelium.core.testsupport.SignedWebhookRequests.SHOPIFY_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// Without the print of a failed request: the body of a make has the signature key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookSignedCallIntegrationTest {

	private static final String GITHUB_HEADER = "X-Hub-Signature-256";

	private static final String HEX = SignedBody.HELLO.signature();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookSignedCallIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	@BeforeEach
	void logInTheOwner() {
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctSignatures")
	void callStartsARunThatNamesTheWebhookWhenTheSignatureIsCorrect(String name, String signature, String header,
			String value) throws Exception {
		SignedWebhook webhook = aWebhook(signature, SignedBody.SIGNATURE_KEY);

		HttpResponse<String> call = calls().signed(webhook.key(), Map.of(header, value), SignedBody.HELLO);

		assertStartedARunOf(webhook, call);
	}

	static Stream<Arguments> correctSignatures() {
		return Stream.of(arguments("GitHub and Zammad", GITHUB_SIGNATURE, GITHUB_HEADER, "sha256=" + HEX),
				arguments("the name of the header in lower case", GITHUB_SIGNATURE, "x-hub-signature-256", "sha256=" + HEX),
				arguments("hex in upper case", GITHUB_SIGNATURE, GITHUB_HEADER, "sha256=" + HEX.toUpperCase(Locale.ROOT)),
				arguments("Jira", """
						{ "header": "X-Hub-Signature", "prefix": "sha256=", "encoding": "hex" }""", "X-Hub-Signature",
						"sha256=" + HEX),
				arguments("Shopify", SHOPIFY_SIGNATURE, "X-Shopify-Hmac-Sha256", SignedBody.HELLO_AS_BASE64),
				arguments("base64 without the = at its end", SHOPIFY_SIGNATURE, "X-Shopify-Hmac-Sha256",
						SignedBody.HELLO_AS_BASE64.replace("=", "")),
				arguments("hex without a prefix", """
						{ "header": "X-Signature", "encoding": "hex" }""", "X-Signature", HEX),
				arguments("base64 with a prefix", """
						{ "header": "X-Signature", "prefix": "v1,", "encoding": "base64" }""", "X-Signature",
						"v1," + SignedBody.HELLO_AS_BASE64));
	}

	/// Core reads the body as a text for the nodes, and the signature must not depend on this text.
	@ParameterizedTest(name = "{0}")
	@EnumSource(names = { "EMPTY", "JSON", "JSON_IN_ISO_8859_1", "NOT_UTF_8", "FORM", "ONE_MEGABYTE" })
	void callStartsARunWhenTheSignatureIsTheOneOfTheBytesOfTheBody(SignedBody body) throws Exception {
		SignedWebhook webhook = aWebhook(GITHUB_SIGNATURE, SignedBody.SIGNATURE_KEY);

		HttpResponse<String> call = calls().signed(webhook.key(), Map.of(GITHUB_HEADER, "sha256=" + body.signature()),
				body);

		assertStartedARunOf(webhook, call);
	}

	/// The other system uses the text that the response showed, and not the bytes from which core made it.
	@Test
	void callStartsARunWhenCoreMadeTheSignatureKey() throws Exception {
		SignedWebhook webhook = SignedWebhookRequests.make(mvc, owner.sessionJwt(), aWorkflow());
		String signature = SignedWebhookRequests.calculatedSignatureOf(webhook.signatureKey(), SignedBody.HELLO.bytes());

		HttpResponse<String> call = calls().signed(webhook.key(), Map.of(GITHUB_HEADER, "sha256=" + signature),
				SignedBody.HELLO);

		assertStartedARunOf(webhook, call);
	}

	@Test
	void callStartsARunWhenTheSignatureKeyHasLettersThatAreNotAscii() throws Exception {
		SignedWebhook webhook = aWebhook(GITHUB_SIGNATURE, SignedBody.SIGNATURE_KEY_WITH_UMLAUTS);

		HttpResponse<String> call = calls().signed(webhook.key(),
				Map.of(GITHUB_HEADER, "sha256=" + SignedBody.HELLO_WITH_UMLAUTS_IN_THE_SIGNATURE_KEY), SignedBody.HELLO);

		assertStartedARunOf(webhook, call);
	}

	private void assertStartedARunOf(SignedWebhook webhook, HttpResponse<String> call) {
		String run = WebhookCalls.runOf(call);
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("run", run)
			.containsEntry("state", "completed")
			.containsEntry("startedBy", Map.of("kind", "webhook", "webhook", webhook.key(), "name", "Ticket system"));
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private SignedWebhook aWebhook(String signature, String signatureKey) {
		return SignedWebhookRequests.make(mvc, owner.sessionJwt(), aWorkflow(), signature, signatureKey);
	}

	private String aWorkflow() {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

}
