package io.opencelium.core.trigger.call;

import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class StartDataIntegrationTest {

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String LINK_ONLY = "link-only";

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String EVENTS = "/events";

	private static final String MESSAGES = "/messages";

	/// Tomcat reads 1,000 parameters of a request and refuses a request with more of them.
	private static final int MORE_THAN_TOMCAT_READS = 1_100;

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, StartDataIntegrationTest.class, () -> dataDir);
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
	void theRequestOfANodeHasTheValuesOfTheQueryTheHeaderAndTheBodyWhenTheCallHasThem() throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, aNodeThatSends("""
				{ "host": "{#webhook.query.$.host}", "count": "{#webhook.query.$.count}",
				  "tags": "{#webhook.query.$.tag}", "event": "{#webhook.header.$.x-event}",
				  "id": "{#webhook.body.$.ticket.id}", "urgent": "{#webhook.body.$.ticket.urgent}",
				  "labels": "{#webhook.body.$.ticket.labels}", "team": "{#webhook.body.$.ticket.team}",
				  "text": "Ticket {#webhook.body.$.ticket.id} of {#webhook.query.$.host}" }"""));

		HttpResponse<String> call = calls().send("POST", webhook.callPath() + "?host=srv1&tag=a&count=5&tag=b",
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), CONTENT_TYPE, "application/json", "X-Event",
						"ticket-created"),
				"""
						{ "ticket": { "id": 4711, "urgent": true, "labels": [ "Größe", 1.50 ], "team": null } }""");

		assertTheNodeSent(WebhookCalls.runOf(call), """
				{ "host": "srv1", "count": "5", "tags": [ "a", "b" ], "event": "ticket-created", "id": 4711,
				  "urgent": true, "labels": [ "Größe", 1.50 ], "team": null, "text": "Ticket 4711 of srv1" }""");
	}

	/// The body of a workflow is JSON, so the last column is the JSON form of the value that the node sends.
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodies")
	void theRequestOfANodeHasTheFullBodyWhenTheNodeReadsAllOfIt(String name, @Nullable String mediaType, String body,
			String value) throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, aNodeThatSends("{ \"all\": \"{#webhook.body}\" }"));
		Map<String, String> headers = new HashMap<>(Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey()));
		if (mediaType != null) {
			headers.put(CONTENT_TYPE, mediaType);
		}

		HttpResponse<String> call = calls().send("POST", webhook.callPath(), headers, body);

		assertTheNodeSent(WebhookCalls.runOf(call), "{ \"all\": " + value + " }");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithACharset")
	void theRequestOfANodeHasTheFullBodyWhenItsMediaTypeHasACharset(String name, String mediaType, byte[] body,
			String value) throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, aNodeThatSends("{ \"all\": \"{#webhook.body}\" }"));

		HttpResponse<String> call = calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), CONTENT_TYPE, mediaType),
				BodyPublishers.ofByteArray(body));

		assertTheNodeSent(WebhookCalls.runOf(call), "{ \"all\": " + value + " }");
	}

	static Stream<Arguments> bodiesWithACharset() {
		return Stream.of(
				arguments("JSON in ISO-8859-1", "application/json;charset=ISO-8859-1",
						"{ \"title\": \"Größe\" }".getBytes(StandardCharsets.ISO_8859_1), "{ \"title\": \"Größe\" }"),
				arguments("a text in UTF-8 with an unknown charset", "text/plain;charset=x-unknown",
						"Größe".getBytes(StandardCharsets.UTF_8), "\"Größe\""));
	}

	static Stream<Arguments> bodies() {
		return Stream.of(
				arguments("JSON", "application/json", "{ \"id\": 4711, \"tags\": [ \"a\" ] }",
						"{ \"id\": 4711, \"tags\": [ \"a\" ] }"),
				arguments("a text", "text/plain;charset=UTF-8", "Größe \"7\"\n", "\"Größe \\\"7\\\"\\n\""),
				arguments("JSON with the media type of a text", "text/plain", "{ \"id\": 5 }", "\"{ \\\"id\\\": 5 }\""),
				arguments("JSON without a media type", null, "[ 1, 2 ]", "\"[ 1, 2 ]\""),
				arguments("incorrect JSON", "application/json", "{ \"id\": ", "\"{ \\\"id\\\": \""),
				arguments("a form", "application/x-www-form-urlencoded", "ticket=4711&text=a%20b+c&ticket=5",
						"\"ticket=4711&text=a%20b+c&ticket=5\""),
				arguments("a form with an incorrect percent-encoding", "application/x-www-form-urlencoded",
						"ticket=100%zz&text=%", "\"ticket=100%zz&text=%\""));
	}

	/// A read of the parameters by Tomcat mixes the form with the query.
	@Test
	void theRequestOfANodeHasNoFieldOfTheFormInTheQueryWhenTheCallHasBoth() throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, aNodeThatSends("""
				{ "host": "{#webhook.query.$.host}", "form": "{#webhook.body}",
				  "ticket": { "$oc_expr": "{#webhook.query.$.ticket} orElse 'none'" } }"""));

		HttpResponse<String> call = calls().send("POST", webhook.link() + "?host=srv1",
				Map.of(CONTENT_TYPE, "application/x-www-form-urlencoded"), "ticket=4711&host=srv2");

		assertTheNodeSent(WebhookCalls.runOf(call), """
				{ "host": "srv1", "form": "ticket=4711&host=srv2", "ticket": "none" }""");
	}

	@Test
	void theRequestOfANodeHasTheValuesWhenTheQueryAndTheFormHaveMoreParametersThanTomcatReads() throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, aNodeThatSends("""
				{ "host": "{#webhook.query.$.host}", "form": "{#webhook.body}" }"""));
		String form = "b=2&".repeat(MORE_THAN_TOMCAT_READS) + "end=1";

		HttpResponse<String> call = calls().send("POST",
				webhook.link() + "?" + "a=1&".repeat(MORE_THAN_TOMCAT_READS) + "host=srv1",
				Map.of(CONTENT_TYPE, "application/x-www-form-urlencoded"), form);

		WebhookCalls.assertShowsNoAccessKey(call, webhook);
		assertTheNodeSent(WebhookCalls.runOf(call), "{ \"host\": \"srv1\", \"form\": \"" + form + "\" }");
	}

	/// Other endpoints have a condition on a parameter, so Spring reads the parameters of this GET to find its endpoint,
	/// and Tomcat refuses this read.
	@Test
	void theRequestOfANodeHasTheValueWhenAGetHasMoreQueryParametersThanTomcatReads() throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, aNodeThatSends("{ \"host\": \"{#webhook.query.$.host}\" }"));

		HttpResponse<String> call = calls().send("GET",
				webhook.link() + "?" + "a=1&".repeat(MORE_THAN_TOMCAT_READS) + "host=srv1", Map.of(), "");

		WebhookCalls.assertShowsNoAccessKey(call, webhook);
		assertTheNodeSent(WebhookCalls.runOf(call), "{ \"host\": \"srv1\" }");
	}

	/// The JDK client refuses this query, so the test writes the call to a socket.
	@Test
	void theRequestOfANodeHasTheTextOfTheCallerWhenThePercentEncodingInTheQueryIsIncorrect() throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, aNodeThatSends("""
				{ "host": "{#webhook.query.$.host}", "note": "{#webhook.query.$.note}",
				  "rate": "{#webhook.query.$.rate}", "city": "{#webhook.query.$.city}" }"""));

		String response = calls().sendText("GET " + webhook.link() + "?host=srv1&note=a%20b%zz&rate=100%&city=K%F6ln&a%20%zz=1"
				+ " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");

		WebhookCalls.assertShowsNoAccessKey(response, webhook);
		String run = WebhookCalls.runOf(response);
		assertTheNodeSent(run, """
				{ "host": "srv1", "note": "a%20b%zz", "rate": "100%", "city": "K%F6ln" }""");
		RunStartData startData = startDataInTheJobMessageOf(run);
		assertThat(startData).as("the start data in the job message").isNotNull();
		assertThat(startData.query()).as("the query in the job message").containsEntry("a%20%zz", List.of("1"));
	}

	@Test
	void theRequestOfANodeHasTheDecodedQueryAndNoValueOfTheBodyWhenTheCallHasNoBody() throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, aNodeThatSends("""
				{ "host": "{#webhook.query.$.host}", "comment": "{#webhook.query.$.comment}",
				  "note": "{#webhook.query.$.note}",
				  "title": { "$oc_expr": "{#webhook.body.$.title} orElse 'none'" } }"""));

		HttpResponse<String> call = calls().send("GET",
				webhook.link() + "?host=Gr%C3%B6%C3%9Fe%20%2B%26%3D%25&comment=&note=a+b", Map.of(), "");

		assertTheNodeSent(WebhookCalls.runOf(call), """
				{ "host": "Größe +&=%", "comment": "", "note": "a b", "title": "none" }""");
	}

	/// The names in the call have another case than the ones that the documentation gives.
	@Test
	void theRequestOfANodeHasTheCookieButNoHeaderWithTheCredentialsOfTheCallWhenTheCallHasThem() throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, aNodeThatSends("""
				{ "cookie": "{#webhook.header.$.Cookie}",
				  "accessKey": { "$oc_expr": "{#webhook.header.$.X-Webhook-Access-Key} orElse 'none'" },
				  "authorization": { "$oc_expr": "{#webhook.header.$.Authorization} orElse 'none'" },
				  "proxyAuthorization": { "$oc_expr": "{#webhook.header.$.Proxy-Authorization} orElse 'none'" } }"""));

		String run = callWithEachCredential(webhook, UUID.randomUUID().toString());

		assertTheNodeSent(run, """
				{ "cookie": "session=4711", "accessKey": "none", "authorization": "none",
				  "proxyAuthorization": "none" }""");
	}

	@Test
	void theRunFailsWithMissingValueWhenANodeReadsTheHeaderAuthorization() throws Exception {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("event_1", aNodeThatSends(EVENTS, "{ \"cookie\": \"{#webhook.header.$.Cookie}\" }"));
		nodes.put("notify_1", aNodeThatSends(MESSAGES, "{ \"token\": \"{#webhook.header.$.Authorization}\" }"));
		Webhook webhook = aWebhook(LINK_AND_KEY, nodes);
		String token = UUID.randomUUID().toString();

		Map<String, Object> run = RunRequests.awaitTheEnd(mvc, callWithEachCredential(webhook, token));

		assertThat(requestsTo(EVENTS)).as("the requests of the first node").hasSize(1);
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(RunAssertions.singleErrorOf(run)).as("the error")
			.containsEntry("alias", "notify_1")
			.containsEntry("path", "/draft/nodes/notify_1/request/body/token")
			.containsEntry("code", "missing-value");
		assertThat(run.toString().contains(token)).as("the token in the run record").isFalse();
		assertThat(requestsTo(MESSAGES)).as("the requests of the second node").isEmpty();
	}

	/// The engine can be on another computer, so core itself must remove the credentials.
	@Test
	void theJobMessageHasTheStartDataWithoutTheHeadersWithACredentialWhenAWebhookStartsTheRun() throws Exception {
		Webhook webhook = aWebhook(LINK_AND_KEY, aNodeThatSends("{ \"text\": \"New ticket\" }"));

		String run = callWithEachCredential(webhook, UUID.randomUUID().toString());
		// Without this wait, the node can send its request during the next test, which counts the requests.
		RunRequests.awaitTheEnd(mvc, run);

		RunStartData startData = startDataInTheJobMessageOf(run);
		assertThat(startData).as("the start data in the job message").isNotNull();
		assertThat(startData.headers().keySet()).as("the names of the headers")
			.map(name -> name.toLowerCase(Locale.ROOT))
			.contains("cookie")
			.doesNotContain("authorization", "proxy-authorization", "x-webhook-access-key");
	}

	/// A proxy that changes the path can give the original link in a header of its own.
	@Test
	void theRequestOfANodeHasNoHeaderWithTheAccessKeyInItsValueWhenAProxySendsTheLink() throws Exception {
		Webhook webhook = aWebhook(LINK_ONLY, aNodeThatSends("""
				{ "event": "{#webhook.header.$.X-Event}",
				  "link": { "$oc_expr": "{#webhook.header.$.X-Original-URL} orElse 'none'" } }"""));

		HttpResponse<String> call = calls().send("POST", webhook.link(),
				Map.of("X-Event", "created", "X-Original-URL", "https://example.com" + webhook.link() + "?a=1"), "");

		assertTheNodeSent(WebhookCalls.runOf(call), """
				{ "event": "created", "link": "none" }""");
	}

	/// The JDK client drops the header Proxy-Authorization without an error, so the test writes the call to a socket.
	private String callWithEachCredential(Webhook webhook, String token) throws Exception {
		String request = "POST " + webhook.callPath() + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
				+ "Content-Length: 0\r\nCookie: session=4711\r\nx-webhook-access-key: " + webhook.accessKey()
				+ "\r\nauthorization: Bearer " + token + "\r\nproxy-authorization: Basic " + token + "\r\n\r\n";
		return WebhookCalls.runOf(calls().sendText(request));
	}

	private @Nullable RunStartData startDataInTheJobMessageOf(String run) {
		return new JobMessageOpen(engineKeys).open(jobMessages.awaitTheOneOf(run)).orElseThrow().message().startData();
	}

	private void assertTheNodeSent(String run, String body) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("errors", List.of())
			.containsEntry("state", "completed");
		assertThat(requestsTo(MESSAGES)).as("the requests of the node")
			.singleElement()
			.satisfies(request -> assertThat(WorkflowRequests.fieldsOf(request.getBodyAsString()))
				.as("the body of the request")
				.isEqualTo(WorkflowRequests.fieldsOf(body)));
	}

	private static List<LoggedRequest> requestsTo(String path) {
		return external.server().findAll(postRequestedFor(urlPathEqualTo(path)));
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(String callForm, String node) {
		return aWebhook(callForm, Map.of("notify_1", node));
	}

	private Webhook aWebhook(String callForm, Map<String, String> nodes) {
		String workflow = WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withNodes(nodes).toString()));
		return WebhookCalls.make(mvc, owner.sessionJwt(), workflow, callForm);
	}

	private static String aNodeThatSends(String body) {
		return aNodeThatSends(MESSAGES, body);
	}

	private static String aNodeThatSends(String path, String body) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"" + external.url() + path
				+ "\", \"request\": { \"body\": " + body + " } }";
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
