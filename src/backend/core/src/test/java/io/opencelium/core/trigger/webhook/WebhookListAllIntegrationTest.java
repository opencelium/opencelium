package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookListAllIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String WORKFLOW_NOT_FOUND = "workflow-not-found";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookListAllIntegrationTest.class, () -> dataDir);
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
	void listGivesTheTenantAdminTheWebhooksOfAnUnsharedWorkflowOnlyWhenTheQueryHasAllTrue() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		String sharedWorkflow = aWorkflowOf(owner, "Move tickets");
		share(owner, sharedWorkflow, admin, "view");
		String unshared = make(aMember(), "Sync tickets");
		String shared = make(owner, sharedWorkflow, "Ticket system");
		String own = make(admin, "Close tickets");

		List<Map<String, @Nullable Object>> withoutAll = listOf(admin);
		MvcTestResult withAllFalse = listWithQuery(admin, "all=false");
		List<Map<String, @Nullable Object>> withAll = listAllOf(admin);

		assertThat(withoutAll).as("the list without all=true").containsExactly(read(admin, own), read(admin, shared));
		assertThat(WebhookRequests.entriesOf(withAllFalse)).as("the list with all=false").isEqualTo(withoutAll);
		assertThat(withAll).as("the list with all=true")
			.containsExactly(read(admin, own), read(admin, shared), read(admin, unshared));
		assertThat(withAll).extracting(entry -> entry.get("access")).containsOnly("admin");
	}

	@Test
	void listWithAWorkflowKeyGivesTheWebhooksWhenTheTenantAdminHasNoAclEntry() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String key = make(owner, workflow, "Ticket system");
		make(owner, "Close tickets");

		MvcTestResult list = listWithQuery(admin, WebhookRequests.workflowQuery(workflow));

		assertThat(WebhookRequests.entriesOf(list)).as("the webhooks of the workflow")
			.containsExactly(read(admin, key));
	}

	@Test
	void listWithAllTrueAndAWorkflowKeyGivesOnlyTheWebhooksOfTheWorkflowWhenTheTenantAdminAsks() {
		LoggedInUser admin = anAdmin();
		String workflow = aWorkflowOf(aMember(), "Sync tickets");
		String key = make(admin, workflow, "Ticket system");
		make(aMember(), "Close tickets");

		MvcTestResult ofTheWorkflow = listWithQuery(admin, allOf(workflow));
		MvcTestResult ofAnUnknownKey = listWithQuery(admin, allOf("4d1e90"));

		assertThat(WebhookRequests.entriesOf(ofTheWorkflow)).as("the webhooks of the workflow")
			.containsExactly(read(admin, key));
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
	}

	@Test
	void listWithAllTrueGivesAccessDeniedWhenTheSenderIsNotTheTenantAdmin() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String shared = aWorkflowOf(owner, "Sync tickets");
		share(owner, shared, sender, "admin");
		make(owner, shared, "Ticket system");
		String own = aWorkflowOf(sender, "Close tickets");
		make(sender, own, "Ticket system");

		MvcTestResult all = listWithQuery(sender, WebhookRequests.ALL_QUERY);
		MvcTestResult allOfTheOwnWorkflow = listWithQuery(sender, allOf(own));

		LoginRequests.assertProblem(all, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		LoginRequests.assertProblem(allOfTheOwnWorkflow, HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	@Test
	void listLeavesOutAWebhookWhenItBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String kept = make(owner, workflow, "Shop");
		String ofAnotherTenant = make(owner, workflow, "Ticket system");
		assertThat(mongo.getCollection(WEBHOOKS)
			.updateOne(new Document("_id", ofAnotherTenant),
					new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount()).as("the webhooks of the other tenant").isEqualTo(1L);

		MvcTestResult ofTheWorkflow = listWithQuery(owner, WebhookRequests.workflowQuery(workflow));

		assertThat(listOf(owner)).as("the list of the owner").containsExactly(read(owner, kept));
		assertThat(WebhookRequests.entriesOf(ofTheWorkflow)).as("the webhooks of the workflow")
			.containsExactly(read(owner, kept));
		LoggedInUser admin = anAdmin();
		assertThat(listAllOf(admin)).as("the list with all=true").containsExactly(read(admin, kept));
	}

	/// A crash can leave a webhook without its workflow.
	@Test
	void listLeavesOutAWebhookWhenItsWorkflowIsMissing() {
		LoggedInUser owner = aMember();
		String kept = make(owner, "Close tickets");
		String missing = aWorkflowOf(owner, "Sync tickets");
		make(owner, missing, "Ticket system");
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
			.deleteOne(new Document("_id", missing))
			.getDeletedCount()).as("the removed workflows").isEqualTo(1L);

		assertThat(listOf(owner)).as("the list of the owner").containsExactly(read(owner, kept));
		LoggedInUser admin = anAdmin();
		assertThat(listAllOf(admin)).as("the list with all=true").containsExactly(read(admin, kept));
	}

	private static String allOf(String workflow) {
		return WebhookRequests.ALL_QUERY + "&" + WebhookRequests.workflowQuery(workflow);
	}

	private List<Map<String, @Nullable Object>> listOf(LoggedInUser reader) {
		return WebhookRequests.entriesOf(WebhookRequests.list(mvc, reader.sessionJwt()));
	}

	private List<Map<String, @Nullable Object>> listAllOf(LoggedInUser reader) {
		return WebhookRequests.entriesOf(listWithQuery(reader, WebhookRequests.ALL_QUERY));
	}

	private MvcTestResult listWithQuery(LoggedInUser reader, String query) {
		return WebhookRequests.listWithQuery(mvc, reader.sessionJwt(), query);
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, reader.sessionJwt(), key));
	}

	private String make(LoggedInUser owner, String nameOfANewWorkflow) {
		return make(owner, aWorkflowOf(owner, nameOfANewWorkflow), "Ticket system");
	}

	private String make(LoggedInUser sender, String workflow, String name) {
		return WebhookRequests
			.keyOf(WebhookRequests.make(mvc, sender.sessionJwt(), WebhookRequests.makeBody(workflow, name)));
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withoutARequest().put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser user, String level) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

}
