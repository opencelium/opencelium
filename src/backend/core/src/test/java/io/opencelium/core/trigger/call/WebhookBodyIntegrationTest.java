package io.opencelium.core.trigger.call;

import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredStartData;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookBodyIntegrationTest {

	private static final String LIMIT = "webhooks.max-body-size-mb";

	private static final String TEXT = "text/plain";

	private static final int ONE_MEGABYTE = 1_048_576;

	private static final int TWO_MEGABYTES = 2_097_152;

	private static final String BODY_TOO_LARGE = "body-too-large";

	private static final String INSTALLATION_SETTINGS = "settings";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookBodyIntegrationTest.class, () -> dataDir);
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
		mongo.getCollection(INSTALLATION_SETTINGS).deleteMany(new Document());
		StoredStartData.removeEach(mongo);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@AfterEach
	void letTheHeldTurnsGo() {
		StoredRuns.removeEachWithoutATurn(mongo);
		jobMessages.reset();
	}

	@ParameterizedTest(name = "{0}, with its length: {1}")
	@CsvSource({ "text/plain, true", "text/plain, false", "application/x-www-form-urlencoded, true",
			"application/x-www-form-urlencoded, false", "application/json, true", "application/json, false" })
	void callStartsARunOnlyWithABodyOf1MegabyteOrLessWhenNobodyChangedTheLimit(String mediaType, boolean withItsLength)
			throws Exception {
		Webhook webhook = aWebhook("parallel", "link-only");
		long before = StoredRuns.count(mongo);

		HttpResponse<String> tooLarge = callWithTheLink(webhook, mediaType, ONE_MEGABYTE + 1, withItsLength);

		WebhookCalls.assertProblem(tooLarge, 413, BODY_TOO_LARGE);
		WebhookCalls.assertShowsNoAccessKey(tooLarge, webhook);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").isEmpty();
		assertCompletes(WebhookCalls.runOf(callWithTheLink(webhook, mediaType, ONE_MEGABYTE, withItsLength)));
	}

	@Test
	void callStartsARunWithABodyUpToTheNewLimitWhenAnInstallationAdminChangesIt() throws Exception {
		Webhook webhook = aWebhook("parallel", "link-only");
		SettingsRequests.set(mvc, LIMIT, "2");

		HttpResponse<String> atTheLimit = callWithTheLink(webhook, TEXT, TWO_MEGABYTES, true);
		HttpResponse<String> tooLarge = callWithTheLink(webhook, TEXT, TWO_MEGABYTES + 1, true);

		assertCompletes(WebhookCalls.runOf(atTheLimit));
		WebhookCalls.assertProblem(tooLarge, 413, BODY_TOO_LARGE);
	}

	/// The size of the body must tell nothing to a caller without the access key.
	@Test
	void callGives404AndNot413WhenTheBodyIsTooLargeAndTheAccessKeyIsIncorrect() throws Exception {
		Webhook webhook = aWebhook("parallel", "link-and-key");
		Webhook withoutItsAccessKey = new Webhook(webhook.key(), UUID.randomUUID().toString());

		HttpResponse<String> withTheAccessKey = callWithTheHeader(webhook, ONE_MEGABYTE + 1);
		HttpResponse<String> withAnotherOne = callWithTheHeader(withoutItsAccessKey, ONE_MEGABYTE + 1);

		WebhookCalls.assertProblem(withTheAccessKey, 413, BODY_TOO_LARGE);
		WebhookCalls.assertProblem(withAnotherOne, 404, "webhook-not-found");
	}

	@Test
	void callGives413AndNot409WhenTheBodyIsTooLargeAndTheWorkflowWithSkipHasAWaitingRun() throws Exception {
		Webhook webhook = aWebhook("skip", "link-and-key");
		RunRequests.holdTheTurns(mvc, jobMessages);
		WebhookCalls.runOf(callWithTheHeader(webhook, 1));

		HttpResponse<String> tooLarge = callWithTheHeader(webhook, ONE_MEGABYTE + 1);
		HttpResponse<String> small = callWithTheHeader(webhook, 1);

		WebhookCalls.assertProblem(tooLarge, 413, BODY_TOO_LARGE);
		WebhookCalls.assertProblem(small, 409, "run-skipped");
	}

	@Test
	void callGives413AndNot429WhenTheBodyIsTooLargeAndTheRunQueueIsFull() throws Exception {
		Webhook webhook = aWebhook("parallel", "link-and-key");
		RunRequests.holdTheTurns(mvc, jobMessages);
		SettingsRequests.set(mvc, "runs.max-waiting", "1");
		WebhookCalls.runOf(callWithTheHeader(webhook, 1));

		HttpResponse<String> tooLarge = callWithTheHeader(webhook, ONE_MEGABYTE + 1);
		HttpResponse<String> small = callWithTheHeader(webhook, 1);

		WebhookCalls.assertProblem(tooLarge, 413, BODY_TOO_LARGE);
		WebhookCalls.assertProblem(small, 429, "too-many-waiting");
	}

	@Test
	void theSettingsApiGives1MegabyteWhenNobodyChangedTheLimit() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(SettingsRequests.valuePath(LIMIT)).isEqualTo(1);
	}

	@ParameterizedTest(name = "{0} MB")
	@ValueSource(ints = { 1, 10 })
	void theSettingsApiAcceptsTheLimitWhenItIsTheLowestOrTheHighestPermittedOne(int megabytes) {
		SettingsRequests.set(mvc, LIMIT, String.valueOf(megabytes));

		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));
		assertThat(read).bodyJson().extractingPath(SettingsRequests.valuePath(LIMIT)).isEqualTo(megabytes);
	}

	@Test
	void theLimitIsInTheInstallationSettingsWhenAnInstallationAdminChangesIt() {
		SettingsRequests.set(mvc, LIMIT, "10");

		Document installation = mongo.getCollection(INSTALLATION_SETTINGS)
			.find(new Document("_id", "installation"))
			.first();
		assertThat(installation).as("the document of the installation settings").isNotNull();
		assertThat(installation.get("webhooks")).isEqualTo(new Document("max-body-size-mb", 10));
	}

	@ParameterizedTest(name = "{0} MB")
	@ValueSource(ints = { 0, 11 })
	void theSettingsApiRefusesTheLimitWhenItIsOutsideItsBounds(int megabytes) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody(LIMIT, String.valueOf(megabytes)));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson()
			.extractingPath("$.errors")
			.asArray()
			.containsExactly(Map.of("key", LIMIT, "problem", "invalid-value"));
		assertThat(mongo.getCollection(INSTALLATION_SETTINGS).countDocuments()).as("the stored settings").isZero();
	}

	private HttpResponse<String> callWithTheLink(Webhook webhook, String mediaType, int bytes, boolean withItsLength)
			throws Exception {
		BodyPublisher body = BodyPublishers.ofString("x".repeat(bytes));
		return new WebhookCalls(port).send("POST", webhook.link(), Map.of("Content-Type", mediaType),
				withItsLength ? body : BodyPublishers.fromPublisher(body));
	}

	private HttpResponse<String> callWithTheHeader(Webhook webhook, int bytes) throws Exception {
		return new WebhookCalls(port).send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type", TEXT), "x".repeat(bytes));
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("errors", List.of())
			.containsEntry("state", "completed");
	}

	private Webhook aWebhook(String secondStart, String callForm) {
		ObjectNode workflow = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", secondStart);
		return WebhookCalls.make(mvc, owner.sessionJwt(),
				WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString())), callForm);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
