package io.opencelium.core.trigger.webhook;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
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
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willThrow;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(StepBeforeTheBody.class)
class WebhookDeleteIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	private static final String WEBHOOK_NOT_FOUND = "webhook-not-found";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookDeleteIntegrationTest.class, () -> dataDir);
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

	@Autowired
	StepBeforeTheBody body;

	@BeforeEach
	void removeEachWebhook() {
		mongo.getCollection(WEBHOOKS).deleteMany(new Document());
		mongo.getCollection(WEBHOOK_TENANTS).deleteMany(new Document());
	}

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@Test
	void deleteGivesNoContentAndOnlyThisWebhookIsGoneWhenAnEditorDeletesIt() throws Exception {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		String entry = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit");
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, entry)).as("the share").hasStatusOk();
		Webhook webhook = aWebhook(owner, workflow);
		Webhook other = aWebhook(owner, workflow);

		MvcTestResult delete = WebhookRequests.delete(mvc, editor.sessionJwt(), webhook.key());

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, webhook);
		assertThat(WebhookRequests.read(mvc, owner.sessionJwt(), other.key())).as("the read of the other webhook")
			.hasStatusOk();
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(other));
	}

	@Test
	void deleteGivesWebhookNotFoundWhenTheWebhookIsGoneAlready() {
		LoggedInUser owner = aMember();
		String key = aWebhook(owner, aWorkflowOf(owner)).key();
		assertThat(WebhookRequests.delete(mvc, owner.sessionJwt(), key)).as("the first delete")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult second = WebhookRequests.delete(mvc, owner.sessionJwt(), key);

		LoginRequests.assertProblem(second, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
	}

	/// Core compares the access key before it reads the body, so the delete comes after that comparison.
	@Test
	void callGives404AndStartsNoRunWhenTheWebhookIsDeletedBeforeTheBodyOfTheCall() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, aWorkflowOf(owner));
		long before = StoredRuns.count(mongo);
		AtomicReference<MvcTestResult> delete = new AtomicReference<>();
		body.set(() -> delete.set(WebhookRequests.delete(mvc, owner.sessionJwt(), webhook.key())));

		HttpResponse<String> call = calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey()), "ticket 4711");

		assertThat(delete.get()).as("the delete before the body").isNotNull().hasStatus(HttpStatus.NO_CONTENT);
		WebhookCalls.assertNotFound(call);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
	}

	/// The 2 writes can be in 2 databases. A call finds no tenant without the second one, so it must go last.
	@Test
	void deleteKeepsAWebhookThatACallFindsUntilTheNextDeleteWhenTheDatabaseDoesNotDeleteTheWebhook() throws Exception {
		LoggedInUser owner = aMember();
		Webhook webhook = aWebhook(owner, aWorkflowOf(owner));
		var failure = new DataAccessResourceFailureException("The database gives no answer.");
		willThrow(failure).given(documents).delete(eq(WebhookDocument.class), any());
		willThrow(failure).given(documents).findAndDelete(eq(WebhookDocument.class), any());

		MvcTestResult failed = WebhookRequests.delete(mvc, owner.sessionJwt(), webhook.key());

		assertThat(failed).failure().rootCause().isSameAs(failure);
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(webhook));
		willCallRealMethod().given(documents).delete(eq(WebhookDocument.class), any());
		willCallRealMethod().given(documents).findAndDelete(eq(WebhookDocument.class), any());
		assertThat(WebhookRequests.delete(mvc, owner.sessionJwt(), webhook.key())).as("the next delete")
			.hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, webhook);
	}

	private void assertGone(LoggedInUser owner, Webhook webhook) throws Exception {
		LoginRequests.assertProblem(WebhookRequests.read(mvc, owner.sessionJwt(), webhook.key()), HttpStatus.NOT_FOUND,
				WEBHOOK_NOT_FOUND);
		WebhookCalls.assertNotFound(calls().withTheHeader(webhook));
		assertThat(numberOf(WEBHOOKS, webhook.key())).as("the stored documents of the deleted webhook").isZero();
		assertThat(numberOf(WEBHOOK_TENANTS, webhook.key())).as("the records with the tenant of the deleted webhook")
			.isZero();
	}

	private long numberOf(String collection, String key) {
		return mongo.getCollection(collection).countDocuments(new Document("_id", key));
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(LoggedInUser owner, String workflow) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), workflow, "link-and-key");
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
