package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SignedWebhookRequests;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willThrow;

/// Without the print of a failed request: the body of a make has the signature key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
class WebhookSignedDeleteIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookSignedDeleteIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@MockitoSpyBean
	TenantDocuments documents;

	@MockitoSpyBean
	SecretProvider secrets;

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	private StoredGlobalVariables storage;

	private LoggedInUser owner;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
		mongo.getCollection(WEBHOOK_TENANTS).deleteMany(new Document());
		mongo.getCollection(StoredGlobalVariables.SECRETS_COLLECTION).deleteMany(new Document());
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		owner = aMember();
	}

	@Test
	void deleteDeletesOnlyTheSecretOfThisWebhookWhenTheWorkflowHas2SignedWebhooks() {
		String workflow = aWorkflow();
		String key = aSignedWebhook(workflow);
		String other = aSignedWebhook(workflow);
		String secretOfTheOther = secretIdOf(other);

		MvcTestResult delete = delete(owner, key);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(key);
		assertThat(storage.secretIds()).as("the secrets of the tenant").containsExactly(secretOfTheOther);
		assertThat(numberOf(WEBHOOKS, other)).as("the stored documents of the other webhook").isEqualTo(1L);
	}

	@Test
	void deleteOfTheWorkflowDeletesTheSecretsOfItsWebhooksWhenTheyAreSigned() {
		String workflow = aWorkflow();
		String first = aSignedWebhook(workflow);
		String second = aSignedWebhook(workflow);
		String secretOfTheOther = secretIdOf(aSignedWebhook(aWorkflow()));

		MvcTestResult delete = WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow);

		assertThat(delete).as("the delete of the workflow").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(first);
		assertGone(second);
		assertThat(storage.secretIds()).as("the secrets of the tenant").containsExactly(secretOfTheOther);
	}

	/// A change of the call form keeps the signature key, so a webhook with an access key can also have one. No request
	/// gives the missing workflow: a crash between the delete of a workflow and the delete of its webhooks does.
	@Test
	void callDeletesTheSecretOfTheWebhookWhenItsWorkflowIsGone() throws Exception {
		String workflow = aWorkflow();
		Webhook webhook = new Webhook(aSignedWebhook(workflow), AccessKey.make().text());
		setInTheWebhook(webhook.key(), new Document("callForm", "link-only").append("accessKeyHash",
				new AccessKey(webhook.accessKey()).hash()));
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
			.deleteOne(new Document("_id", workflow))
			.getDeletedCount()).as("the removed workflows").isEqualTo(1L);

		WebhookCalls.assertNotFound(new WebhookCalls(port).withTheHeader(webhook));

		assertGone(webhook.key());
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEmpty();
	}

	@Test
	void deleteKeepsTheWebhookAndItsSecretWhenTheSenderHasOnlyView() {
		LoggedInUser reader = aMember();
		String workflow = aWorkflow();
		String entry = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view");
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, entry)).as("the share").hasStatusOk();
		String key = aSignedWebhook(workflow);
		String secretId = secretIdOf(key);

		MvcTestResult delete = delete(reader, key);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(numberOf(WEBHOOKS, key)).as("the stored documents of the webhook").isEqualTo(1L);
		assertThat(storage.secretIds()).as("the secrets of the tenant").containsExactly(secretId);
	}

	/// A webhook that is still stored must not name a deleted secret.
	@Test
	void deleteKeepsTheSecretUntilTheNextDeleteWhenTheDatabaseDoesNotDeleteTheWebhook() {
		String key = aSignedWebhook(aWorkflow());
		String secretId = secretIdOf(key);
		var failure = new DataAccessResourceFailureException("The database gives no answer.");
		willThrow(failure).given(documents).delete(eq(WebhookDocument.class), any());
		willThrow(failure).given(documents).findAndDelete(eq(WebhookDocument.class), any());

		delete(owner, key);

		assertThat(numberOf(WEBHOOKS, key)).as("the stored documents of the webhook").isEqualTo(1L);
		assertThat(storage.secretIds()).as("the secrets of the tenant").containsExactly(secretId);
		willCallRealMethod().given(documents).delete(eq(WebhookDocument.class), any());
		willCallRealMethod().given(documents).findAndDelete(eq(WebhookDocument.class), any());
		assertThat(delete(owner, key)).as("the next delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(key);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEmpty();
	}

	/// The text of an exception can hold the secret ID, as the text of this one does.
	@Test
	void deleteGivesNoContentAndWrites1WarningWithoutTheSecretIdWhenTheDeleteOfTheSecretFails(CapturedOutput output) {
		String key = aSignedWebhook(aWorkflow());
		String secretId = secretIdOf(key);
		willAnswer(delete -> {
			SecretReference reference = delete.getArgument(0);
			throw new DataAccessResourceFailureException("No answer to the delete of " + reference.id() + ".");
		}).given(secrets).delete(any());
		int before = output.getAll().length();

		MvcTestResult delete = delete(owner, key);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(key);
		String written = output.getAll().substring(before);
		assertThat(written.lines().filter(line -> line.contains(" WARN ") && line.contains(key)))
			.as("the warnings with the webhook key").hasSize(1);
		assertThat(written).as("the log of the delete").doesNotContain(secretId);
	}

	private void assertGone(String key) {
		LoginRequests.assertProblem(WebhookRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				"webhook-not-found");
		assertThat(numberOf(WEBHOOKS, key)).as("the stored documents of the webhook").isZero();
		assertThat(numberOf(WEBHOOK_TENANTS, key)).as("the records with the tenant of the webhook").isZero();
	}

	private long numberOf(String collection, String key) {
		return mongo.getCollection(collection).countDocuments(new Document("_id", key));
	}

	private String secretIdOf(String key) {
		Document stored = mongo.getCollection(WEBHOOKS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored webhook").isNotNull();
		Set<String> secretIds = storage.secretIds();
		assertThat(secretIds).as("the secrets of the tenant")
			.filteredOn(secretId -> StoredGlobalVariables.names(stored, secretId))
			.hasSize(1);
		return secretIds.stream()
			.filter(secretId -> StoredGlobalVariables.names(stored, secretId))
			.findFirst()
			.orElseThrow();
	}

	private void setInTheWebhook(String key, Document fields) {
		assertThat(mongo.getCollection(WEBHOOKS)
			.updateOne(new Document("_id", key), new Document("$set", fields))
			.getModifiedCount()).as("the changed webhooks").isEqualTo(1L);
	}

	private MvcTestResult delete(LoggedInUser sender, String key) {
		return WebhookRequests.delete(mvc, sender.sessionJwt(), key);
	}

	private String aSignedWebhook(String workflow) {
		return SignedWebhookRequests.make(mvc, owner.sessionJwt(), workflow).key();
	}

	private String aWorkflow() {
		String workflow = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID()).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
