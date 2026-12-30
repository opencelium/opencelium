package io.opencelium.core.trigger.call;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.SignedBody;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.SignedWebhookRequests.GITHUB_SIGNATURE;
import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has a signature key or shows an access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookSignedDataIntegrationTest {

	private static final String MESSAGES = "/messages";

	private static final String SIGNATURE_HEADER = "X-Hub-Signature-256";

	private static final String SIGNATURE = "sha256=" + SignedBody.JSON.signature();

	private static final Map<String, String> HEADERS_OF_GITHUB = Map.of(SIGNATURE_HEADER, SIGNATURE, "X-GitHub-Event",
			"issues", "X-GitHub-Delivery", "72d3162e");

	private static final String A_NODE_THAT_READS_THE_HEADERS = """
			{ "event": "{#webhook.header.$.X-GitHub-Event}", "delivery": "{#webhook.header.$.X-GitHub-Delivery}",
			  "number": "{#webhook.body.$.issue.number}", "title": "{#webhook.body.$.issue.title}",
			  "signature": { "$oc_expr": "{#webhook.header.$.X-Hub-Signature-256} orElse 'none'" } }""";

	private static final String VALUES_WITHOUT_THE_SIGNATURE = """
			{ "event": "issues", "delivery": "72d3162e", "number": 4711, "title": "Größe", "signature": "none" }""";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookSignedDataIntegrationTest.class, () -> dataDir);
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

	@Autowired
	RecordedJobMessages jobMessages;

	@Autowired
	EngineKeys engineKeys;

	private LoggedInUser owner;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheExternalSystemAndTheJobMessages() {
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
		jobMessages.reset();
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void theRequestOfANodeHasEachOtherHeaderButNotTheSignatureWhenTheCallIsSigned() throws Exception {
		String webhook = aSignedWebhook(A_NODE_THAT_READS_THE_HEADERS);

		HttpResponse<String> call = calls().signed(webhook, HEADERS_OF_GITHUB, SignedBody.JSON);

		assertTheNodeSent(WebhookCalls.runOf(call), VALUES_WITHOUT_THE_SIGNATURE);
	}

	@Test
	void theRunFailsWithMissingValueWhenANodeReadsTheHeaderWithTheSignature() throws Exception {
		String webhook = aSignedWebhook("{ \"signature\": \"{#webhook.header.$.X-Hub-Signature-256}\" }");

		HttpResponse<String> call = calls().signed(webhook, HEADERS_OF_GITHUB, SignedBody.JSON);

		Map<String, Object> run = RunRequests.awaitTheEnd(mvc, WebhookCalls.runOf(call));
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(RunAssertions.singleErrorOf(run)).as("the error")
			.containsEntry("alias", "notify_1")
			.containsEntry("path", "/draft/nodes/notify_1/request/body/signature")
			.containsEntry("code", "missing-value");
		assertThat(run.toString()).as("the run record").doesNotContain(SignedBody.JSON.signature());
		assertThat(external.server().findAll(postRequestedFor(urlPathEqualTo(MESSAGES)))).as("the requests of the node")
			.isEmpty();
	}

	/// The engine can be on another computer, so core itself must remove the signature. A caller with HTTP/2 sends the names
	/// in lower case.
	@Test
	void theJobMessageHasEachHeaderWithoutACredentialButNotTheSignatureWhenTheCallIsSigned() throws Exception {
		String webhook = aSignedWebhook("{ \"text\": \"New issue\" }");

		HttpResponse<String> call = calls().signed(webhook,
				Map.of("x-hub-signature-256", SIGNATURE, "x-github-event", "issues", "User-Agent", "GitHub-Hookshot/1",
						"Cookie", "session=4711", "Authorization", "Bearer token-of-the-other-system"),
				SignedBody.JSON);

		String run = WebhookCalls.runOf(call);
		// Without this wait, the node can send its request during the next test, which counts the requests.
		RunRequests.awaitTheEnd(mvc, run);
		RunStartData startData = startDataInTheJobMessageOf(run);
		assertThat(startData).as("the start data in the job message").isNotNull();
		Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		headers.putAll(startData.headers());
		assertThat(headers).as("the headers in the job message")
			.containsEntry("x-github-event", List.of("issues"))
			.containsEntry("user-agent", List.of("GitHub-Hookshot/1"))
			.containsEntry("cookie", List.of("session=4711"))
			.containsEntry("content-type", List.of("application/json"));
		assertThat(startData.headers().keySet()).as("the names of the headers")
			.map(name -> name.toLowerCase(Locale.ROOT))
			.doesNotContain("x-hub-signature-256", "authorization");
	}

	/// The signature would be correct again after a change of the call form to `signed`.
	@ParameterizedTest(name = "{0}, the access key in the {1}")
	@CsvSource({ "link-only, link", "link-only, header", "link-and-key, header" })
	void theRequestOfANodeHasEachOtherHeaderButNotTheSignatureWhenTheCallHasAnAccessKey(String callForm, String place)
			throws Exception {
		MvcTestResult make = WebhookRequests.make(mvc, owner.sessionJwt(),
				SignedWebhookRequests.makeBodyWith(aWorkflowWithANodeThatSends(A_NODE_THAT_READS_THE_HEADERS),
						"\"callForm\": \"" + callForm + "\", \"signature\": " + GITHUB_SIGNATURE));
		Webhook webhook = new Webhook(WebhookRequests.keyOf(make), WebhookRequests.accessKeyOf(make));
		Map<String, String> headers = new HashMap<>(HEADERS_OF_GITHUB);
		headers.put("Content-Type", "application/json");
		if (place.equals("header")) {
			headers.put(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey());
		}

		HttpResponse<String> call = calls().send("POST", place.equals("link") ? webhook.link() : webhook.callPath(),
				headers, "{ \"issue\": { \"number\": 4711, \"title\": \"Größe\" } }");

		assertTheNodeSent(WebhookCalls.runOf(call), VALUES_WITHOUT_THE_SIGNATURE);
	}

	private @Nullable RunStartData startDataInTheJobMessageOf(String run) {
		return new JobMessageOpen(engineKeys).open(jobMessages.awaitTheOneOf(run)).orElseThrow().message().startData();
	}

	private void assertTheNodeSent(String run, String body) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("errors", List.of())
			.containsEntry("state", "completed");
		assertThat(external.server().findAll(postRequestedFor(urlPathEqualTo(MESSAGES)))).as("the requests of the node")
			.singleElement()
			.satisfies(request -> assertThat(WorkflowRequests.fieldsOf(request.getBodyAsString()))
				.as("the body of the request")
				.isEqualTo(WorkflowRequests.fieldsOf(body)));
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private String aSignedWebhook(String bodyOfTheNode) {
		return SignedWebhookRequests
			.make(mvc, owner.sessionJwt(), aWorkflowWithANodeThatSends(bodyOfTheNode), GITHUB_SIGNATURE,
					SignedBody.SIGNATURE_KEY)
			.key();
	}

	private String aWorkflowWithANodeThatSends(String body) {
		String node = "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + external.url() + MESSAGES
				+ "\", \"request\": { \"body\": " + body + " } }";
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withNode("notify_1", node).toString()));
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
