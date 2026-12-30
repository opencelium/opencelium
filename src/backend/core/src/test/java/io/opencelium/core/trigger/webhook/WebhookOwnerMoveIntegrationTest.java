package io.opencelium.core.trigger.webhook;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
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
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(StepBeforeTheBody.class)
class WebhookOwnerMoveIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String ENABLED = "enabled";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookOwnerMoveIntegrationTest.class, () -> dataDir);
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
	}

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@Test
	void callGives404UntilAnEditorSwitchesTheWebhookOnWhenTheWorkflowGotANewOwner() throws Exception {
		LoggedInUser ben = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(ben, "Sync tickets");
		share(ben, workflow, editor);
		Webhook webhook = aWebhook(ben, workflow, true);
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(webhook));

		moveTheWorkflowsOf(ben, aMember());

		WebhookCalls.assertNotFound(calls().withTheHeader(webhook));
		MvcTestResult switchOn = WebhookRequests.change(mvc, editor.sessionJwt(), webhook.key(), "{\"enabled\": true}");
		assertThat(switchOn).as("the switch-on by the editor").hasStatusOk();
		WebhookCalls.assertStartedARun(mvc, calls().withTheHeader(webhook));
	}

	@Test
	void deleteOfAUserSwitchesOffOnlyTheWebhooksOfItsWorkflowsWhenTheWorkflowsGetANewOwner() {
		LoggedInUser ben = aMember();
		LoggedInUser newOwner = aMember();
		LoggedInUser dora = aMember();
		String workflow = aWorkflowOf(ben, "Sync tickets");
		String workflowOfDora = aWorkflowOf(dora, "Sync tickets");
		share(dora, workflowOfDora, ben);
		String first = aWebhook(ben, workflow, true).key();
		String second = aWebhook(ben, workflow, true).key();
		String offBefore = aWebhook(ben, workflow, false).key();
		String ofTheOtherWorkflow = aWebhook(ben, aWorkflowOf(ben, "Sync orders"), true).key();
		String ofDora = aWebhook(ben, workflowOfDora, true).key();
		String ofTheNewOwner = aWebhook(newOwner, aWorkflowOf(newOwner, "Close tickets"), true).key();
		Map<String, @Nullable Object> firstBefore = read(ben, first);
		Map<String, @Nullable Object> secondBefore = read(ben, second);
		Map<String, @Nullable Object> offBeforeBefore = read(ben, offBefore);
		Map<String, @Nullable Object> ofTheOtherWorkflowBefore = read(ben, ofTheOtherWorkflow);
		Map<String, @Nullable Object> ofDoraBefore = read(dora, ofDora);
		Map<String, @Nullable Object> ofTheNewOwnerBefore = read(newOwner, ofTheNewOwner);

		moveTheWorkflowsOf(ben, newOwner);

		assertThat(read(newOwner, first)).isEqualTo(switchedOff(firstBefore));
		assertThat(read(newOwner, second)).isEqualTo(switchedOff(secondBefore));
		assertThat(read(newOwner, ofTheOtherWorkflow)).isEqualTo(switchedOff(ofTheOtherWorkflowBefore));
		assertThat(read(newOwner, offBefore)).as("the webhook that was off before").isEqualTo(offBeforeBefore);
		assertThat(read(dora, ofDora)).as("the webhook of a workflow of another owner").isEqualTo(ofDoraBefore)
			.containsEntry(ENABLED, true);
		assertThat(read(newOwner, ofTheNewOwner)).as("the webhook that the new owner had before")
			.isEqualTo(ofTheNewOwnerBefore)
			.containsEntry(ENABLED, true);
	}

	/// A call between the 2 writes would start a run with the access levels of the new owner, who can be an admin.
	@Test
	void deleteOfAUserSwitchesTheWebhookOffBeforeTheWriteOfTheNewOwnerWhenItMovesTheWorkflow() {
		LoggedInUser ben = aMember();
		LoggedInUser newOwner = aMember();
		String key = aWebhook(ben, aWorkflowOf(ben, "Sync tickets"), true).key();
		List<Object> enabledAtTheMove = new ArrayList<>();
		willAnswer(write -> {
			Class<?> type = write.getArgument(0);
			if (mongo.getCollectionName(type).equals(StoredWorkflows.COLLECTION)) {
				enabledAtTheMove.add(webhookDocument(key).get(ENABLED));
			}
			return write.callRealMethod();
		}).given(documents).update(any(), any(), any());

		moveTheWorkflowsOf(ben, newOwner);

		assertThat(enabledAtTheMove).as("enabled at each write of a workflow").isNotEmpty().containsOnly(false);
	}

	/// Core compares the access key before it reads the body, so the move comes after that comparison.
	@Test
	void callGives404AndStartsNoRunWhenTheWorkflowGetsANewOwnerBeforeTheBodyOfTheCall() throws Exception {
		LoggedInUser ben = aMember();
		LoggedInUser newOwner = aMember();
		Webhook webhook = aWebhook(ben, aWorkflowOf(ben, "Sync tickets"), true);
		long before = StoredRuns.count(mongo);
		AtomicReference<Map<String, @Nullable Object>> afterTheMove = new AtomicReference<>();
		body.set(() -> {
			moveTheWorkflowsOf(ben, newOwner);
			afterTheMove.set(read(newOwner, webhook.key()));
		});

		HttpResponse<String> call = calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey()), "ticket 4711");

		assertThat(afterTheMove.get()).as("the read of the new owner before the body").isNotNull();
		WebhookCalls.assertNotFound(call);
		assertThat(StoredRuns.count(mongo)).as("the stored run records").isEqualTo(before);
	}

	/// The self-host mode has only 1 tenant, so the test moves 1 of the 2 stored webhooks to another tenant.
	@Test
	void deleteOfAUserChangesNoWebhookOfAnotherTenantWhenItSwitchesTheWebhookOfTheCurrentTenantOff() {
		LoggedInUser ben = aMember();
		LoggedInUser newOwner = aMember();
		String workflow = aWorkflowOf(ben, "Sync tickets");
		String key = aWebhook(ben, workflow, true).key();
		String elsewhere = aWebhook(ben, workflow, true).key();
		mongo.getCollection(WEBHOOKS)
			.updateOne(new Document("_id", elsewhere),
					new Document("$set", new Document("tenantId", "another-tenant")));
		Document elsewhereBefore = webhookDocument(elsewhere);

		moveTheWorkflowsOf(ben, newOwner);

		assertThat(read(newOwner, key)).containsEntry(ENABLED, false);
		assertThat(webhookDocument(elsewhere)).as("the webhook of the other tenant")
			.isEqualTo(elsewhereBefore)
			.containsEntry("tenantId", "another-tenant")
			.containsEntry(ENABLED, true);
	}

	private void moveTheWorkflowsOf(LoggedInUser owner, LoggedInUser newOwner) {
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), owner.userId(),
				newOwner.userId())).as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
	}

	private static Map<String, @Nullable Object> switchedOff(Map<String, @Nullable Object> read) {
		assertThat(read).as("the webhook before the move").containsEntry(ENABLED, true);
		Map<String, @Nullable Object> changed = new HashMap<>(read);
		changed.put(ENABLED, false);
		return changed;
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, reader.sessionJwt(), key));
	}

	private Document webhookDocument(String key) {
		Document stored = mongo.getCollection(WEBHOOKS).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored webhook").isNotNull();
		return stored;
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(LoggedInUser sender, String workflow, boolean enabled) {
		return WebhookCalls.make(mvc, sender.sessionJwt(), workflow, enabled, "link-and-key");
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withoutARequest().put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser editor) {
		String entry = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit");
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, entry)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
