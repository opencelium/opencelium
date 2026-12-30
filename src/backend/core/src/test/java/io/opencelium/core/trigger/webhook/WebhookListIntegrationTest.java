package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookListIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String LINK_AND_KEY = "link-and-key";

	private static final String LINK_ONLY = "link-only";

	private static final String WORKFLOW_NOT_FOUND = "workflow-not-found";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookListIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
	}

	@Test
	void listGivesTheReadFormOfEachWebhookWhenTheSenderOwnsAWorkflowAndHasEditOnAnother() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String own = aWorkflowOf(editor, "Close tickets");
		String shared = aWorkflowOf(owner, "Sync tickets");
		share(owner, shared, InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit"));
		String on = WebhookCalls.make(mvc, editor.sessionJwt(), shared, true, LINK_AND_KEY).key();
		String off = WebhookCalls.make(mvc, editor.sessionJwt(), own, false, LINK_ONLY).key();

		List<Map<String, @Nullable Object>> list = listOf(editor);

		assertThat(list).as("the list").containsExactly(read(editor, off), read(editor, on));
		assertThat(list.getFirst()).containsEntry("enabled", false)
			.containsEntry("callForm", LINK_ONLY)
			.containsEntry("access", "admin");
		assertThat(list.getLast()).containsEntry("enabled", true)
			.containsEntry("callForm", LINK_AND_KEY)
			.containsEntry("callPath", "/api/webhooks/" + on + "/call")
			.containsEntry("access", "edit");
	}

	/// An assertion about an access key compares inside and shows no value.
	@Test
	void listAndReadShowNeitherAnAccessKeyNorItsHashWhenTheSenderOwnsTheWorkflow() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		List<Webhook> webhooks = List.of(WebhookCalls.make(mvc, owner.sessionJwt(), workflow, LINK_AND_KEY),
				WebhookCalls.make(mvc, owner.sessionJwt(), workflow, LINK_ONLY));

		MvcTestResult list = WebhookRequests.list(mvc, owner.sessionJwt());

		assertThat(WebhookRequests.entriesOf(list)).as("the list").hasSize(2);
		for (Webhook webhook : webhooks) {
			assertShowsNeitherTheAccessKeyNorItsHash(list, webhook);
			MvcTestResult read = WebhookRequests.read(mvc, owner.sessionJwt(), webhook.key());
			assertThat(read).as("the read").hasStatusOk();
			assertShowsNeitherTheAccessKeyNorItsHash(read, webhook);
		}
	}

	private static void assertShowsNeitherTheAccessKeyNorItsHash(MvcTestResult response, Webhook webhook) {
		String body = LoginRequests.bodyOf(response);
		assertThat(body.contains(webhook.accessKey())).as("the access key in the response").isFalse();
		assertThat(body.contains(new AccessKey(webhook.accessKey()).hash())).as("the hash in the response").isFalse();
	}

	@ParameterizedTest(name = "for everyone: {0}")
	@ValueSource(booleans = { false, true })
	void listGivesOnlyTheWebhooksOfTheSharedWorkflowWhenTheSenderHasNoRoleAndOnlyView(boolean everyone) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String shared = aWorkflowOf(owner, "Sync tickets");
		share(owner, shared, everyone ? InvokerRequests.shareWithEveryoneBody("view")
				: InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view"));
		String shop = make(owner, shared, "Shop");
		String tickets = make(owner, shared, "Ticket system");
		make(owner, aWorkflowOf(owner, "Close tickets"), "Ticket system");

		List<Map<String, @Nullable Object>> list = listOf(reader);

		assertThat(list).as("the list").containsExactly(read(reader, shop), read(reader, tickets));
		assertThat(list).extracting(entry -> entry.get("access")).containsOnly("view");
	}

	@Test
	void listGivesAnEmptyArrayWhenTheSenderHasNoAccessToAWorkflow() {
		LoggedInUser owner = aMember();
		make(owner, aWorkflowOf(owner, "Sync tickets"), "Ticket system");

		assertThat(listOf(aMember())).as("the list").isEmpty();
	}

	/// A webhook key of a make is random, so the test gives the 2 webhooks with 1 name their keys.
	@Test
	void listOrdersByWorkflowNameThenWebhookNameThenWebhookKeyWhenTheNamesDifferInCase() {
		LoggedInUser reader = aMember();
		LoggedInUser other = aMember();
		String sync = aWorkflowOf(reader, "Sync tickets");
		String syncOfTheOther = aWorkflowOf(other, "sync tickets");
		share(other, syncOfTheOther, InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view"));
		setKey(make(reader, sync, "Charlie"), "7c20e2");
		String alpha = make(reader, sync, "Alpha");
		setKey(make(other, syncOfTheOther, "Charlie"), "7c20e1");
		String bravo = make(other, syncOfTheOther, "bravo");
		String delta = make(reader, aWorkflowOf(reader, "Close tickets"), "Delta");

		assertThat(listOf(reader)).as("the list")
			.extracting(entry -> entry.get("key"))
			.containsExactly(delta, alpha, bravo, "7c20e1", "7c20e2");
	}

	@Test
	void listWithAWorkflowKeyGivesOnlyTheWebhooksOfTheWorkflowWhenTheSenderHasView() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String sync = aWorkflowOf(owner, "Sync tickets");
		String close = aWorkflowOf(owner, "Close tickets");
		String withoutAWebhook = aWorkflowOf(owner, "Move tickets");
		for (String workflow : List.of(sync, close, withoutAWebhook)) {
			share(owner, workflow, InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view"));
		}
		String tickets = make(owner, sync, "Ticket system");
		String shop = make(owner, sync, "Shop");
		make(owner, close, "Ticket system");

		MvcTestResult ofSync = listOfTheWorkflow(reader, sync);
		MvcTestResult ofTheOther = listOfTheWorkflow(reader, withoutAWebhook);

		assertThat(WebhookRequests.entriesOf(ofSync)).as("the webhooks of the workflow")
			.containsExactly(read(reader, shop), read(reader, tickets));
		assertThat(WebhookRequests.entriesOf(ofTheOther)).as("the webhooks of the workflow without one").isEmpty();
	}

	@Test
	void listWithAWorkflowKeyGivesTheResponseOfAnUnknownKeyWhenTheSenderHasNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		make(owner, workflow, "Ticket system");

		MvcTestResult withoutAccess = listOfTheWorkflow(other, workflow);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult ofAnUnknownKey = listOfTheWorkflow(other, workflow);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	private List<Map<String, @Nullable Object>> listOf(LoggedInUser reader) {
		return WebhookRequests.entriesOf(WebhookRequests.list(mvc, reader.sessionJwt()));
	}

	private MvcTestResult listOfTheWorkflow(LoggedInUser reader, String workflow) {
		return WebhookRequests.listWithQuery(mvc, reader.sessionJwt(), WebhookRequests.workflowQuery(workflow));
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, reader.sessionJwt(), key));
	}

	private String make(LoggedInUser sender, String workflow, String name) {
		return WebhookRequests
			.keyOf(WebhookRequests.make(mvc, sender.sessionJwt(), WebhookRequests.makeBody(workflow, name)));
	}

	private void setKey(String key, String newKey) {
		Document stored = mongo.getCollection(WEBHOOKS).findOneAndDelete(new Document("_id", key));
		assertThat(stored).as("the stored webhook").isNotNull();
		stored.put("_id", newKey);
		mongo.getCollection(WEBHOOKS).insertOne(stored);
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withoutARequest().put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void share(LoggedInUser owner, String workflow, String body) {
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
