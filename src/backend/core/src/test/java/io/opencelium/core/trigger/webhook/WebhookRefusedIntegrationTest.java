package io.opencelium.core.trigger.webhook;

import java.io.IOException;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static io.opencelium.core.testsupport.ScheduleRequests.lastRun;
import static io.opencelium.core.testsupport.WebhookRequests.noRefusedCall;
import static io.opencelium.core.testsupport.WebhookRequests.refused;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(StepBeforeTheBody.class)
@ExtendWith(OutputCaptureExtension.class)
class WebhookRefusedIntegrationTest {

	private static final String NOW = "2030-01-02T02:00:00Z";

	private static final String LATER = "2030-01-02T02:01:00Z";

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(Instant.parse(NOW));

	private static final String WEBHOOKS = "webhooks";

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String LINK_ONLY = "link-only";

	private static final String PARALLEL = "parallel";

	private static final String SKIP = "skip";

	private static final String WEBHOOK_OFF = "webhook-off";

	private static final String WRONG_CALL_FORM = "wrong-call-form";

	private static final String THE_HOST = """
			[ { "in": "query", "path": "$.host", "type": "text", "required": true } ]""";

	private static final int ONE_MEGABYTE = 1_048_576;

	private static final int CALLS_AT_THE_SAME_TIME = 20;

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static final Set<String> FIELDS_OF_AN_EARLIER_VERSION = Set.of("_id", "_class", "tenantId", "workflowKey",
			"name", "enabled", "callForm", "parameters", "accessKeyHash");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookRefusedIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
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
	RecordedJobMessages jobMessages;

	@Autowired
	StepBeforeTheBody body;

	private LoggedInUser owner;

	@BeforeEach
	void removeTheDataOfTheLastTestAndSetTheClock() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
		mongo.getCollection("settings").deleteMany(new Document());
		CLOCK.set(Instant.parse(NOW));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@AfterEach
	void removeTheStepAndLetTheHeldTurnsGo() {
		body.clear();
		StoredRuns.removeEachWithoutATurn(mongo);
		jobMessages.reset();
	}

	@Test
	void refusedHasTheCount0AndNoReasonWhenEachCallStartedARun() throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);
		assertShows(webhook, noRefusedCall());

		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(webhook));

		assertShows(webhook, noRefusedCall());
	}

	@ParameterizedTest(name = "{0}, the access key in the link: {1}")
	@CsvSource({ LINK_AND_KEY + ", false", LINK_ONLY + ", true", LINK_AND_KEY + ", true" })
	void refusedCountsTheCallWithWebhookOffWhenTheWebhookIsOff(String callForm, boolean inTheLink) throws Exception {
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowWith(PARALLEL), false, callForm);

		WebhookCalls.assertNotFound(inTheLink ? calls().withTheLink("GET", webhook) : calls().withTheHeader(webhook));

		assertShows(webhook, refused(1, NOW, WEBHOOK_OFF));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "GET", "POST" })
	void refusedCountsTheCallWithWrongCallFormWhenTheAccessKeyOfLinkAndKeyIsInTheLink(String method) throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);

		WebhookCalls.assertNotFound(calls().withTheLink(method, webhook));

		assertShows(webhook, refused(1, NOW, WRONG_CALL_FORM));
	}

	/// The first call has the correct access key, so that the test also sees a changed time and a changed reason.
	@ParameterizedTest(name = "enabled: {0}")
	@CsvSource({ "true, " + WRONG_CALL_FORM, "false, " + WEBHOOK_OFF })
	void refusedDoesNotCountTheCallWhenTheAccessKeyIsIncorrectOrAbsent(boolean enabled, String code) throws Exception {
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowWith(PARALLEL), enabled, LINK_AND_KEY);
		Webhook other = aWebhook(PARALLEL, LINK_ONLY);
		WebhookCalls.assertNotFound(enabled ? calls().withTheLink("GET", webhook) : calls().withTheHeader(webhook));
		CLOCK.set(Instant.parse(LATER));

		String storedHash = new AccessKey(webhook.accessKey()).hash();
		for (String incorrect : List.of(UUID.randomUUID().toString(), other.accessKey(), storedHash)) {
			Webhook withoutItsAccessKey = new Webhook(webhook.key(), incorrect);
			WebhookCalls.assertNotFound(calls().withTheHeader(withoutItsAccessKey));
			WebhookCalls.assertNotFound(calls().withTheLink("GET", withoutItsAccessKey));
		}
		WebhookCalls.assertNotFound(calls().send("POST", webhook.callPath(), Map.of(), ""));

		assertThat(read(webhook)).as("the read").containsEntry("refused", refused(1, NOW, code));
		assertThat(read(other)).as("the webhook with the other access key").containsEntry("refused", noRefusedCall());
	}

	@Test
	void refusedCountsTheCallWithBodyTooLargeWhenTheBodyIsAboveTheLimit() throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = callWithTheBody(webhook, "x".repeat(ONE_MEGABYTE + 1));

		WebhookCalls.assertProblem(call, 413, "body-too-large");
		assertCountsTheCallWithoutARun(webhook, "body-too-large", before);
	}

	@Test
	void refusedCountsTheCallWithParametersIncorrectWhenTheCallHasNoValueForARequiredParameter() throws Exception {
		Webhook webhook = aWebhookWithTheHost(LINK_AND_KEY);
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().withTheHeader(webhook);

		WebhookCalls.assertProblem(call, 400, "parameters-incorrect");
		assertCountsTheCallWithoutARun(webhook, "parameters-incorrect", before);
	}

	@Test
	void refusedCountsTheCallWithRunSkippedAndTheLastRunStaysWhenTheWorkflowHasSkipAndAnOpenRun() throws Exception {
		Webhook webhook = aWebhook(SKIP, LINK_AND_KEY);
		jobMessages.hold();
		String open = WebhookCalls.runOf(calls().withTheHeader(webhook));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.runs()).as("the runs with a turn").contains(open));
		long before = StoredRuns.count(mongo);
		CLOCK.set(Instant.parse(LATER));

		HttpResponse<String> call = calls().withTheHeader(webhook);

		WebhookCalls.assertProblem(call, 409, "run-skipped");
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
		assertShows(webhook, refused(1, LATER, "run-skipped"));
		assertThat(read(webhook)).as("the read").containsEntry("lastRun", lastRun(open, NOW, "waiting"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "runs.max-waiting", "runs.max-waiting-per-workflow" })
	void refusedCountsTheCallWithTooManyWaitingWhenTheRunQueueIsFull(String limit) throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);
		RunRequests.holdTheTurns(mvc, jobMessages);
		SettingsRequests.set(mvc, limit, "1");
		WebhookCalls.runOf(calls().withTheHeader(webhook));
		long before = StoredRuns.count(mongo);

		HttpResponse<String> call = calls().withTheHeader(webhook);

		WebhookCalls.assertProblem(call, 429, "too-many-waiting");
		assertCountsTheCallWithoutARun(webhook, "too-many-waiting", before);
	}

	@Test
	void refusedDoesNotCountTheCallWhenTheDatabaseRefusesTheRunRecord() throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(webhook));
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			WebhookCalls.assertProblem(calls().withTheHeader(webhook), 500, "start-failed");
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		assertShows(webhook, noRefusedCall());
	}

	@Test
	void refusedDoesNotCountTheCallWhenItsBodyBreaksOff(CapturedOutput output) throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);

		callAndBreakOffTheBody(webhook);

		assertThat(output.getAll()
			.lines()
			.filter(line -> line.contains(webhook.key()) && line.contains("its body did not arrive in full")))
			.as("the lines of the application log with the failed call")
			.hasSize(1);
		assertShows(webhook, noRefusedCall());
	}

	/// Core closes the connection only after the end of the call, so the next read also sees a count that came last.
	private void callAndBreakOffTheBody(Webhook webhook) throws IOException {
		String start = "POST " + webhook.callPath() + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: text/plain\r\n"
				+ "Content-Length: 100\r\n" + WebhookCalls.ACCESS_KEY_HEADER + ": " + webhook.accessKey()
				+ "\r\n\r\nticket 4711";
		try (Socket connection = new Socket(HttpCalls.SERVER_ADDRESS, port)) {
			connection.setSoTimeout((int) LONGEST_WAIT.toMillis());
			connection.getOutputStream().write(start.getBytes(StandardCharsets.US_ASCII));
			connection.shutdownOutput();
			connection.getInputStream().readAllBytes();
		}
	}

	@Test
	void refusedDoesNotCountTheCallWhenItsBodyIsMultipart() throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);

		HttpResponse<String> call = calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type",
						"multipart/form-data; boundary=oc"),
				"--oc--");

		WebhookCalls.assertProblem(call, 415, "unsupported-media-type");
		assertShows(webhook, noRefusedCall());
	}

	@Test
	void refusedCountsTheReasonsTogetherAndShowsTheLastOneUntilTheNextRefusedCallWhenTheyDiffer() throws Exception {
		Webhook webhook = aWebhookWithTheHost(LINK_AND_KEY);
		WebhookCalls.assertNotFound(calls().withTheLink("GET", webhook));

		CLOCK.set(Instant.parse(LATER));
		WebhookCalls.assertProblem(calls().withTheHeader(webhook), 400, "parameters-incorrect");
		assertShows(webhook, refused(2, LATER, "parameters-incorrect"));

		WebhookCalls.assertStartedARun(mvc, calls().send("POST", webhook.callPath() + "?host=srv1",
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey()), ""));
		assertShows(webhook, refused(2, LATER, "parameters-incorrect"));
	}

	/// Core compares the access key again after the read of the body, and the old one is incorrect then.
	@Test
	void refusedDoesNotCountTheCallWhenItsAccessKeyIsReplacedBeforeItsBody() throws Exception {
		Webhook old = aWebhook(PARALLEL, LINK_AND_KEY);
		AtomicReference<Webhook> replaced = new AtomicReference<>();
		body.set(() -> replaced.set(new Webhook(old.key(), WebhookRequests
			.newAccessKeyOf(WebhookRequests.replaceTheAccessKey(mvc, owner.sessionJwt(), old.key())))));

		WebhookCalls.assertNotFound(callWithTheBody(old, "ticket 4711"));

		assertThat(replaced.get()).as("the webhook with the new access key before the body").isNotNull();
		assertShows(old, noRefusedCall());
		WebhookCalls.assertNotFound(calls().withTheLink("GET", replaced.get()));
		assertShows(old, refused(1, NOW, WRONG_CALL_FORM));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{"enabled": false}           | webhook-off
			{"callForm": "link-and-key"} | wrong-call-form
			""")
	void refusedCountsTheCall1TimeWhenAChangeBeforeItsBodyRefusesIt(String change, String code) throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_ONLY);
		AtomicReference<MvcTestResult> changed = new AtomicReference<>();
		body.set(() -> changed.set(change(webhook, change)));

		WebhookCalls.assertNotFound(calls().send("POST", webhook.link(), Map.of(), "ticket 4711"));

		assertThat(changed.get()).as("the change before the body").isNotNull().hasStatusOk();
		assertShows(webhook, refused(1, NOW, code));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"name\": \"Shop\"}", "{\"enabled\": false}", "{\"callForm\": \"link-only\"}",
			"{\"parameters\": []}" })
	void changeKeepsTheRefusedCallsWhenItChangesAField(String change) throws Exception {
		Webhook webhook = aWebhookWithTheHost(LINK_AND_KEY);
		WebhookCalls.assertNotFound(calls().withTheLink("GET", webhook));
		CLOCK.set(Instant.parse(LATER));

		MvcTestResult response = change(webhook, change);

		assertThat(WebhookRequests.fieldsOf(response)).as("the response of the change")
			.containsEntry("refused", refused(1, NOW, WRONG_CALL_FORM))
			.isEqualTo(read(webhook));
	}

	@Test
	void aNewAccessKeyKeepsTheRefusedCallsWhenTheWebhookHasOne() throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);
		WebhookCalls.assertNotFound(calls().withTheLink("GET", webhook));

		MvcTestResult replacement = WebhookRequests.replaceTheAccessKey(mvc, owner.sessionJwt(), webhook.key());

		WebhookRequests.newAccessKeyOf(replacement);
		assertThat(WebhookRequests.withoutTheAccessKey(replacement)).as("the response with the new access key")
			.containsEntry("refused", refused(1, NOW, WRONG_CALL_FORM))
			.isEqualTo(read(webhook));
	}

	/// The move to a new owner switches the webhook off.
	@Test
	void deleteOfTheOwnerKeepsTheRefusedCallsWhenTheWorkflowGetsANewOwner() throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);
		WebhookCalls.assertNotFound(calls().withTheLink("GET", webhook));
		String newOwner = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		assertThat(UserRequests.delete(mvc, newOwner, owner.userId())).as("the delete of the owner")
			.hasStatus(HttpStatus.NO_CONTENT);

		assertThat(WebhookRequests.fieldsOf(WebhookRequests.read(mvc, newOwner, webhook.key()))).as("the read")
			.containsEntry("enabled", false)
			.containsEntry("refused", refused(1, NOW, WRONG_CALL_FORM));
	}

	@Test
	void changeOfTheNameKeepsTheRefusedCallThatComesBetweenItsReadAndItsWrite() {
		String workflow = aWorkflowWith(PARALLEL);
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, false, LINK_AND_KEY);
		AtomicBoolean refusedInBetween = OtherWrite.afterExaminations(workflows, 2,
				() -> WebhookCalls.assertNotFound(calls().sendWithTheHeader(webhook).join()), workflow);

		assertThat(change(webhook, "{\"name\": \"Shop\"}")).as("the change").hasStatusOk();

		assertThat(refusedInBetween).as("the refused call came between the read and the write").isTrue();
		assertThat(read(webhook)).as("the read").containsEntry("name", "Shop")
			.containsEntry("refused", refused(1, NOW, WEBHOOK_OFF));
	}

	@Test
	void refusedCountsEachCallAndTheChangeStaysWhen20CallsAndAChangeComeAtTheSameTime() throws Exception {
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowWith(PARALLEL), false, LINK_AND_KEY);

		List<CompletableFuture<HttpResponse<String>>> sent = Stream.generate(() -> calls().sendWithTheHeader(webhook))
			.limit(CALLS_AT_THE_SAME_TIME)
			.toList();
		assertThat(change(webhook, "{\"name\": \"Shop\"}")).as("the change").hasStatusOk();
		for (CompletableFuture<HttpResponse<String>> call : sent) {
			WebhookCalls.assertNotFound(HttpCalls.responseOf(call));
		}

		assertShows(webhook, refused(20, NOW, WEBHOOK_OFF));
		assertThat(read(webhook)).as("the read").containsEntry("name", "Shop").containsEntry("enabled", false);
	}

	@Test
	void refusedHasTheCount0AndTheNextCallCountsWhenAnEarlierVersionStoredTheWebhook() throws Exception {
		Webhook webhook = aWebhook(PARALLEL, LINK_AND_KEY);
		Document stored = mongo.getCollection(WEBHOOKS).find(new Document("_id", webhook.key())).first();
		assertThat(stored).as("the stored webhook").isNotNull();
		stored.keySet().retainAll(FIELDS_OF_AN_EARLIER_VERSION);
		mongo.getCollection(WEBHOOKS).replaceOne(new Document("_id", webhook.key()), stored);
		assertShows(webhook, noRefusedCall());

		WebhookCalls.assertNotFound(calls().withTheLink("GET", webhook));

		assertShows(webhook, refused(1, NOW, WRONG_CALL_FORM));
	}

	private void assertCountsTheCallWithoutARun(Webhook webhook, String code, long runsBefore) {
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(runsBefore);
		assertShows(webhook, refused(1, NOW, code));
	}

	/// The webhook must be the only one of the owner.
	private void assertShows(Webhook webhook, Map<String, @Nullable Object> refused) {
		Map<String, @Nullable Object> read = read(webhook);
		assertThat(read).as("the read").containsEntry("refused", refused);
		assertThat(WebhookRequests.entriesOf(WebhookRequests.list(mvc, owner.sessionJwt()))).as("the list")
			.containsExactly(read);
	}

	private Map<String, @Nullable Object> read(Webhook webhook) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, owner.sessionJwt(), webhook.key()));
	}

	private MvcTestResult change(Webhook webhook, String json) {
		return WebhookRequests.change(mvc, owner.sessionJwt(), webhook.key(), json);
	}

	private HttpResponse<String> callWithTheBody(Webhook webhook, String text) throws Exception {
		return calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type", "text/plain"), text);
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(String secondStart, String callForm) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflowWith(secondStart), callForm);
	}

	private Webhook aWebhookWithTheHost(String callForm) {
		return WebhookCalls.makeWithParameters(mvc, owner.sessionJwt(), aWorkflowWith(PARALLEL), callForm, THE_HOST);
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
