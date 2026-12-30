package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willCallRealMethod;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookWorkflowDeleteIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookWorkflowDeleteIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@MockitoSpyBean
	TenantDocuments documents;

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
		mongo.getCollection(WEBHOOK_TENANTS).deleteMany(new Document());
	}

	@Test
	void deleteOfAWorkflowDeletesOnlyItsWebhooksWhenTheOwnerHas2WorkflowsWithWebhooks() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String on = aWebhookOf(owner, workflow, true);
		String off = aWebhookOf(owner, workflow, false);
		String ofTheOtherWorkflow = aWebhookOf(owner, aWorkflowOf(owner, "Sync orders"), true);
		Map<String, @Nullable Object> otherBefore = read(owner, ofTheOtherWorkflow);

		MvcTestResult delete = WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow);

		assertThat(delete).as("the delete of the workflow").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, on);
		assertGone(owner, off);
		assertThat(read(owner, ofTheOtherWorkflow)).as("the webhook of the other workflow").isEqualTo(otherBefore);
		assertThat(numberOf(WEBHOOK_TENANTS, ofTheOtherWorkflow)).as("the records with the tenant of the other webhook")
			.isEqualTo(1L);
	}

	/// The access changes after its first examination and directly before the write of the delete.
	@Test
	void deleteOfAWorkflowKeepsItsWebhooksUntilTheWorkflowIsGoneWhenTheSenderLosesTheAccessLevelDelete() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String key = aWebhookOf(owner, workflow, true);
		setLevel(workflow, sender, "delete");
		Map<String, @Nullable Object> before = read(owner, key);
		AtomicBoolean otherWrite = beforeTheDeleteOfAWorkflow(() -> setLevel(workflow, sender, "edit"));

		MvcTestResult refused = WorkflowRequests.delete(mvc, sender.sessionJwt(), workflow);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(refused, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(read(owner, key)).as("the webhook after the refused delete").isEqualTo(before);
		assertThat(numberOf(WEBHOOK_TENANTS, key)).as("the records with the tenant after the refused delete")
			.isEqualTo(1L);
		setLevel(workflow, sender, "delete");
		assertThat(WorkflowRequests.delete(mvc, sender.sessionJwt(), workflow))
			.as("the delete with the access level delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	/// The self-host mode has only 1 tenant, so the test moves 1 of the 2 stored webhooks to another tenant.
	@Test
	void deleteOfAWorkflowDeletesNoWebhookOfAnotherTenantWhenTheWebhookHasTheSameWorkflowKey() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String key = aWebhookOf(owner, workflow, true);
		String elsewhere = aWebhookOf(owner, workflow, true);
		for (String collection : List.of(WEBHOOKS, WEBHOOK_TENANTS)) {
			assertThat(mongo.getCollection(collection)
				.updateOne(new Document("_id", elsewhere),
						new Document("$set", new Document("tenantId", "another-tenant")))
				.getModifiedCount()).as("the documents of the other tenant in %s", collection).isEqualTo(1L);
		}

		MvcTestResult delete = WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow);

		assertThat(delete).as("the delete of the workflow").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
		assertThat(numberOf(WEBHOOKS, elsewhere)).as("the webhook of the other tenant").isEqualTo(1L);
		assertThat(numberOf(WEBHOOK_TENANTS, elsewhere)).as("the record of the other tenant").isEqualTo(1L);
	}

	/// The 2 writes can be in 2 databases. A webhook without its record stays for ever: no call finds its tenant, so no
	/// call can delete it.
	@Test
	void deleteOfAWorkflowKeepsAWebhookThatTheNextCallDeletesWhenTheDatabaseDoesNotDeleteTheWebhook() throws Exception {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		Webhook webhook = WebhookCalls.make(mvc, owner.sessionJwt(), workflow, "link-and-key");
		AtomicBoolean failed = new AtomicBoolean();
		Answer<Object> noAnswer = _ -> {
			failed.set(true);
			throw new DataAccessResourceFailureException("The database gives no answer.");
		};
		willAnswer(noAnswer).given(documents).delete(eq(WebhookDocument.class), any());
		willAnswer(noAnswer).given(documents).findAndDelete(eq(WebhookDocument.class), any());

		WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow);

		assertThat(failed).as("a delete of the webhook failed").isTrue();
		assertThat(numberOf(WEBHOOKS, webhook.key())).as("the stored documents of the webhook").isEqualTo(1L);
		assertThat(numberOf(WEBHOOK_TENANTS, webhook.key())).as("the records with the tenant of the webhook")
			.isEqualTo(1L);
		willCallRealMethod().given(documents).delete(eq(WebhookDocument.class), any());
		willCallRealMethod().given(documents).findAndDelete(eq(WebhookDocument.class), any());
		WebhookCalls.assertNotFound(new WebhookCalls(port).withTheHeader(webhook));
		assertGone(owner, webhook.key());
	}

	private AtomicBoolean beforeTheDeleteOfAWorkflow(Runnable otherWrite) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			Class<?> type = invocation.getArgument(0);
			if (mongo.getCollectionName(type).equals(StoredWorkflows.COLLECTION) && done.compareAndSet(false, true)) {
				otherWrite.run();
			}
			return invocation.callRealMethod();
		}).given(documents).delete(any(), any());
		return done;
	}

	/// The stored documents count too: without its workflow, a webhook gives 404 also when core still keeps it.
	private void assertGone(LoggedInUser reader, String key) {
		LoginRequests.assertProblem(WebhookRequests.read(mvc, reader.sessionJwt(), key), HttpStatus.NOT_FOUND,
				"webhook-not-found");
		assertThat(numberOf(WEBHOOKS, key)).as("the stored documents of the webhook").isZero();
		assertThat(numberOf(WEBHOOK_TENANTS, key)).as("the records with the tenant of the webhook").isZero();
	}

	private long numberOf(String collection, String key) {
		return mongo.getCollection(collection).countDocuments(new Document("_id", key));
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, reader.sessionJwt(), key));
	}

	private void setLevel(String workflow, LoggedInUser user, String level) {
		StoredWorkflows.setField(mongo, workflow, "acl", List.of(userEntry(user, level)));
	}

	private String aWebhookOf(LoggedInUser owner, String workflow, boolean enabled) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), workflow, enabled, "link-and-key").key();
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withoutARequest().put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
