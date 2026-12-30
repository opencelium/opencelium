package io.opencelium.core.trigger.call;

import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookCallRefusalIntegrationTest {

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String LINK_ONLY = "link-only";

	private static final String PARALLEL = "parallel";

	private static final String SKIP = "skip";

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// Far more than the part of the body that the test sends.
	private static final int ANNOUNCED_BYTES = 64 * 1_048_576;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookCallRefusalIntegrationTest.class, () -> dataDir);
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
	RecordedJobMessages jobMessages;

	private LoggedInUser owner;

	@BeforeEach
	void useTheDefaultSettings() {
		mongo.getCollection("settings").deleteMany(new Document());
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@AfterEach
	void letTheHeldTurnsGo() {
		StoredRuns.removeEachWithoutATurn(mongo);
		jobMessages.reset();
	}

	enum Sent {

		NOTHING, CORRECT, INCORRECT, OF_ANOTHER_WEBHOOK, STORED_HASH

	}

	@ParameterizedTest(name = "{0}, {1}, link: {2}, header: {3}")
	@CsvSource({ "link-and-key, POST, NOTHING, INCORRECT", "link-and-key, POST, NOTHING, NOTHING",
			"link-and-key, POST, NOTHING, OF_ANOTHER_WEBHOOK", "link-and-key, POST, NOTHING, STORED_HASH",
			"link-and-key, POST, CORRECT, NOTHING", "link-and-key, GET, CORRECT, NOTHING",
			"link-only, GET, INCORRECT, NOTHING", "link-only, POST, INCORRECT, NOTHING",
			"link-only, GET, OF_ANOTHER_WEBHOOK, NOTHING", "link-only, GET, STORED_HASH, NOTHING",
			"link-only, POST, NOTHING, INCORRECT", "link-only, POST, NOTHING, NOTHING" })
	void callGivesTheResponseOfAnUnknownWebhookAndStartsNoRunWhenTheAccessKeyOrItsPlaceIsIncorrect(String callForm,
			String method, Sent inTheLink, Sent inTheHeader) throws Exception {
		Webhook webhook = aWebhook(aWorkflowWith(PARALLEL), callForm);
		String path = inTheLink == Sent.NOTHING ? webhook.callPath()
				: webhook.callPath() + "/" + accessKeyFor(inTheLink, webhook);
		Map<String, String> headers = inTheHeader == Sent.NOTHING ? Map.of()
				: Map.of(WebhookCalls.ACCESS_KEY_HEADER, accessKeyFor(inTheHeader, webhook));

		assertGivesTheResponseOfAnUnknownWebhook(webhook, method, path, headers);
	}

	private String accessKeyFor(Sent sent, Webhook webhook) {
		return switch (sent) {
			case NOTHING -> throw new IllegalArgumentException("The call has no access key here.");
			case CORRECT -> webhook.accessKey();
			case INCORRECT -> UUID.randomUUID().toString();
			case OF_ANOTHER_WEBHOOK -> aWebhook(aWorkflowWith(PARALLEL), LINK_ONLY).accessKey();
			case STORED_HASH -> storedHashOf(webhook);
		};
	}

	private String storedHashOf(Webhook webhook) {
		Document stored = mongo.getCollection(WEBHOOKS).find(new Document("_id", webhook.key())).first();
		assertThat(stored).as("the stored webhook").isNotNull().containsKey("accessKeyHash");
		return stored.getString("accessKeyHash");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { LINK_AND_KEY, LINK_ONLY })
	void callGivesTheResponseOfAnUnknownWebhookAndStartsNoRunWhenTheWebhookIsOff(String callForm) throws Exception {
		Webhook off = WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowWith(PARALLEL), false, callForm);

		assertGivesTheResponseOfAnUnknownWebhook(off, "POST", off.callPath(), headerOf(off));
		if (callForm.equals(LINK_ONLY)) {
			assertGivesTheResponseOfAnUnknownWebhook(off, "GET", off.link(), Map.of());
		}
	}

	/// The first write of a make keeps the key and the tenant of the webhook. After a crash, only this record is there.
	@Test
	void callGivesTheResponseOfAnUnknownWebhookAndKeepsTheRecordOfItsTenantWhenACrashLeftNoWebhook() throws Exception {
		Webhook webhook = aWebhook(aWorkflowWith(PARALLEL), LINK_AND_KEY);
		remove(WEBHOOKS, webhook.key());

		assertGivesTheResponseOfAnUnknownWebhook(webhook, "POST", webhook.callPath(), headerOf(webhook));

		assertThat(numberOf(WEBHOOK_TENANTS, webhook.key())).as("the records with the tenant of the webhook").isEqualTo(1L);
	}

	/// As after a crash between the delete of a workflow and the delete of its webhooks.
	@Test
	void callGivesTheResponseOfAnUnknownWebhookAndDeletesTheWebhookWhenItsWorkflowIsGone() throws Exception {
		String workflow = aWorkflowWith(PARALLEL);
		Webhook webhook = aWebhook(workflow, LINK_AND_KEY);
		remove(StoredWorkflows.COLLECTION, workflow);

		assertGivesTheResponseOfAnUnknownWebhook(webhook, "POST", webhook.callPath(), headerOf(webhook));

		assertThat(numberOf(WEBHOOKS, webhook.key())).as("the stored webhooks with the key").isZero();
		assertThat(numberOf(WEBHOOK_TENANTS, webhook.key())).as("the records with the tenant of the webhook").isZero();
	}

	private long numberOf(String collection, String key) {
		return mongo.getCollection(collection).countDocuments(new Document("_id", key));
	}

	private void remove(String collection, String key) {
		assertThat(mongo.getCollection(collection).deleteOne(new Document("_id", key)).getDeletedCount())
			.as("the removed documents of %s", collection).isEqualTo(1L);
	}

	/// The call sends only the start of the body that it announces. When core reads the body first, it gives no response.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "application/json", "application/x-www-form-urlencoded" })
	void callGives404WithoutTheRestOfTheBodyWhenTheAccessKeyIsIncorrect(String mediaType) throws Exception {
		Webhook webhook = aWebhook(aWorkflowWith(PARALLEL), LINK_AND_KEY);
		String request = "POST " + webhook.callPath() + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: " + mediaType
				+ "\r\nContent-Length: " + ANNOUNCED_BYTES + "\r\n" + WebhookCalls.ACCESS_KEY_HEADER + ": "
				+ UUID.randomUUID() + "\r\n\r\n" + "x".repeat(1_024);

		try (Socket connection = new Socket(HttpCalls.SERVER_ADDRESS, port)) {
			connection.setSoTimeout((int) LONGEST_WAIT.toMillis());
			connection.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
			String statusLine = new String(connection.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);

			assertThat(statusLine).as("the start of the response").isEqualTo("HTTP/1.1 404");
		}
	}

	@Test
	void callGivesRunSkippedAndKeepsNoRunWhenTheWorkflowHasSkipAndAnOpenRun() throws Exception {
		Webhook webhook = aWebhook(aWorkflowWith(SKIP), LINK_ONLY);
		jobMessages.hold();
		String open = WebhookCalls.runOf(calls().withTheLink("GET", webhook));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.runs()).as("the runs with a turn").contains(open));

		assertIsRefusedWithoutARun(webhook, 409, "run-skipped");

		Webhook withoutItsAccessKey = new Webhook(webhook.key(), UUID.randomUUID().toString());
		assertThat(calls().withTheLink("GET", withoutItsAccessKey).statusCode())
			.as("the status code with an incorrect access key during the open run").isEqualTo(404);
		jobMessages.letGo();
		assertCompletes(open);
		assertCompletes(WebhookCalls.runOf(calls().withTheLink("GET", webhook)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "runs.max-waiting", "runs.max-waiting-per-workflow" })
	void callGivesTooManyWaitingAndKeepsNoRunWhenTheRunQueueIsFull(String setting) throws Exception {
		Webhook webhook = aWebhook(aWorkflowWith(PARALLEL), LINK_ONLY);
		RunRequests.holdTheTurns(mvc, jobMessages);
		SettingsRequests.set(mvc, setting, "1");
		String waiting = WebhookCalls.runOf(calls().withTheLink("GET", webhook));

		assertIsRefusedWithoutARun(webhook, 429, "too-many-waiting");

		jobMessages.letGo();
		assertCompletes(waiting);
		assertCompletes(WebhookCalls.runOf(calls().withTheLink("GET", webhook)));
	}

	@Test
	void callGivesRunSkippedAndNotTooManyWaitingWhenARunOfTheWorkflowWithSkipWaitsInAFullRunQueue() throws Exception {
		Webhook webhook = aWebhook(aWorkflowWith(SKIP), LINK_ONLY);
		RunRequests.holdTheTurns(mvc, jobMessages);
		SettingsRequests.set(mvc, "runs.max-waiting", "1");
		WebhookCalls.runOf(calls().withTheLink("GET", webhook));

		assertIsRefusedWithoutARun(webhook, 409, "run-skipped");
	}

	private void assertIsRefusedWithoutARun(Webhook webhook, int status, String code) throws Exception {
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().withTheLink("GET", webhook);

		WebhookCalls.assertProblem(call, status, code);
		WebhookCalls.assertShowsNoAccessKey(call, webhook);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
	}

	/// A difference would tell a caller without the access key that the webhook exists.
	private void assertGivesTheResponseOfAnUnknownWebhook(Webhook webhook, String method, String path,
			Map<String, String> headers) throws Exception {
		Webhook unknown = new Webhook("no-webhook", UUID.randomUUID().toString());
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().send(method, path, headers, "");
		HttpResponse<String> ofAnUnknownWebhook = calls().withTheHeader(unknown);

		assertThat(WebhookCalls.codeOfTheProblem(call, 404)).as("the error code of the call")
			.isInstanceOfSatisfying(String.class, code -> assertThat(code).isNotBlank());
		WebhookCalls.assertShowsNoAccessKey(call, webhook);
		assertThat(answerOf(call)).as("the answer").isEqualTo(answerOf(ofAnUnknownWebhook));
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
	}

	private static List<Object> answerOf(HttpResponse<String> call) {
		Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		headers.putAll(call.headers().map());
		headers.remove("Date");
		return List.of(call.statusCode(), headers, call.body());
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
	}

	private static Map<String, String> headerOf(Webhook webhook) {
		return Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey());
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(String workflow, String callForm) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), workflow, callForm);
	}

	private String aWorkflowWith(String secondStart) {
		ObjectNode workflow = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", secondStart);
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
