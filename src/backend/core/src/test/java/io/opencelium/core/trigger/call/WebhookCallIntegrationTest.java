package io.opencelium.core.trigger.call;

import java.nio.file.Path;
import java.util.Map;

import org.json.JSONException;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookCallIntegrationTest {

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String LINK_ONLY = "link-only";

	/// Above the 8 KB that each other open endpoint accepts.
	private static final int LARGE_BODY = 20 * 1024;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookCallIntegrationTest.class, () -> dataDir);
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

	@AfterEach
	void letTheHeldTurnsGo() {
		jobMessages.reset();
	}

	@Test
	void callStartsARunThatNamesTheWebhookWhenThePostHasTheAccessKeyInTheHeader() throws Exception {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		Webhook webhook = aWebhook(owner, workflow, LINK_AND_KEY);

		String run = WebhookCalls.runOf(calls().withTheHeader(webhook));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("run", run)
			.containsEntry("state", "completed")
			.containsEntry("startedBy", startedBy(webhook))
			.extractingByKey("workflow")
			.isEqualTo(WorkflowRequests
				.fieldsOf("{ \"key\": \"" + workflow + "\", \"name\": \"Sync tickets\", \"revision\": 1 }"));
	}

	@ParameterizedTest(name = "{0}, the access key in the {1}")
	@CsvSource({ "GET, link", "POST, link", "POST, header" })
	void callStartsARunThatNamesTheWebhookWhenTheCallFormIsLinkOnly(String method, String place) throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, aWorkflowOf(owner), LINK_ONLY);

		String run = WebhookCalls.runOf(place.equals("link") ? calls().withTheLink(method, webhook)
				: calls().withTheHeader(webhook));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("startedBy", startedBy(webhook));
	}

	@Test
	void callGives200BeforeTheRunGetsItsTurnWhenNoTurnIsFree() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, aWorkflowOf(owner), LINK_AND_KEY);
		RunRequests.holdTheTurns(mvc, jobMessages);

		String run = WebhookCalls.runOf(calls().withTheHeader(webhook));

		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record during the wait")
			.containsEntry("state", "waiting")
			.containsEntry("startedBy", startedBy(webhook));
		jobMessages.letGo();
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
	}

	/// The other system decides about its headers. Core must not take a header for its own login or its own form.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "Authorization, Bearer token-of-the-other-system", "Accept, application/xml",
			"Content-Type, application/x-www-form-urlencoded" })
	void callStartsARunWhenTheOtherSystemSendsAHeaderOfItsOwn(String header, String value) throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, aWorkflowOf(owner), LINK_AND_KEY);

		String run = WebhookCalls.runOf(calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), header, value), "ticket=4711"));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
	}

	@Test
	void callStartsARunWhenTheBodyIsLargerThanTheLimitOfTheOtherOpenEndpoints() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, aWorkflowOf(owner), LINK_AND_KEY);

		String run = WebhookCalls.runOf(calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "Content-Type", "application/json"),
				"{\"text\": \"" + "x".repeat(LARGE_BODY) + "\"}"));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
	}

	@Test
	void theRunUsesTheLastSavedVersionWhenTheWorkflowChangesAfterTheMakeOfTheWebhook() throws Exception {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		Webhook webhook = aWebhook(owner, workflow, LINK_AND_KEY);
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), workflow, "\"1\"", workflowBody("Sync all tickets")))
			.as("the change of the workflow").hasStatusOk();

		String run = WebhookCalls.runOf(calls().withTheHeader(webhook));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("state", "completed")
			.extractingByKey("workflow")
			.isEqualTo(WorkflowRequests
				.fieldsOf("{ \"key\": \"" + workflow + "\", \"name\": \"Sync all tickets\", \"revision\": 2 }"));
	}

	@Test
	void theRunFailsWithOnlyOwnerLockedWhenTheOwnerOfTheWorkflowIsLocked() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, aWorkflowOf(owner), LINK_AND_KEY);
		lock(owner);

		String run = WebhookCalls.runOf(calls().withTheHeader(webhook));

		assertFailedWithOnlyOwnerLocked(run);
	}

	@Test
	void theRunCompletesWhenTheEditorWhoMadeTheWebhookIsLocked() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit")))
			.as("the share of the workflow").hasStatusOk();
		Webhook webhook = aWebhook(editor, workflow, LINK_AND_KEY);
		lock(editor);

		String run = WebhookCalls.runOf(calls().withTheHeader(webhook));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
	}

	private void assertFailedWithOnlyOwnerLocked(String run) throws JSONException {
		RunAssertions.assertFailed(RunRequests.awaitTheEnd(mvc, run), "[ { \"code\": \"owner-locked\" } ]");
	}

	private static Map<String, Object> startedBy(Webhook webhook) {
		return Map.of("kind", "webhook", "webhook", webhook.key(), "name", "Ticket system");
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(LoggedInUser maker, String workflow, String callForm) {
		return WebhookCalls.make(mvc, maker.sessionJwt(), workflow, callForm);
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflowBody("Sync tickets")));
	}

	private static String workflowBody(String name) {
		return WorkflowFixture.withoutARequest().put("name", name).toString();
	}

	private void lock(LoggedInUser user) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(),
				"{\"locked\": true}")).as("the lock").hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
