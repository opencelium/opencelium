package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WebhookAccessIntegrationTest {

	private static final String WEBHOOKS = "webhooks";

	private static final String WEBHOOK_TENANTS = "webhook_tenants";

	private static final String NAME = "Ticket system";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String WORKFLOW_NOT_FOUND = "workflow-not-found";

	private static final String WEBHOOK_NOT_FOUND = "webhook-not-found";

	private static final String LOCK = "{\"locked\": true}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookAccessIntegrationTest.class, () -> dataDir);
	}

	@MockitoSpyBean
	WebhookTenantsRepository webhookTenants;

	@MockitoSpyBean
	WorkflowsForTriggers workflows;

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
		mongo.getCollection(WEBHOOK_TENANTS).deleteMany(new Document());
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, edit", "false, delete", "false, admin", "true, edit", "true, delete" })
	void makeShowsTheAccessKeyWhenTheSenderHasNoRoleAndEditOrHigher(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = withoutARole();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, everyone ? null : editor, level);

		MvcTestResult make = make(editor, workflow, NAME);

		WebhookRequests.accessKeyOf(make);
		assertThat(WebhookRequests.fieldsOf(read(editor, WebhookRequests.keyOf(make)))).containsEntry("access", level);
	}

	@Test
	void makeGivesStatus201WhenTheTenantAdminHasNoAclEntry() {
		LoggedInUser admin = anAdmin();
		String workflow = aWorkflowOf(aMember());

		MvcTestResult make = make(admin, workflow, NAME);

		assertThat(WebhookRequests.fieldsOf(read(admin, WebhookRequests.keyOf(make)))).containsEntry("access", "admin");
	}

	/// The access comes before the name, so an incorrect name gives the same response.
	@ParameterizedTest(name = "for everyone: {0}, {1}, name: {2}")
	@CsvSource({ "false, view, " + NAME, "true, view, " + NAME, "false, execute, " + NAME, "false, view, ''" })
	void makeGivesAccessDeniedAndKeepsNothingWhenTheSenderHasNoEdit(boolean everyone, String level, String name) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, everyone ? null : reader, level);

		MvcTestResult make = make(reader, workflow, name);

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThatNothingIsStored();
	}

	/// The access comes before the name, so an incorrect name must not show that the workflow exists.
	@ParameterizedTest(name = "name: {0}")
	@ValueSource(strings = { NAME, "" })
	void makeGivesTheResponseOfAnUnknownWorkflowKeyWhenTheSenderHasNoAccess(String name) {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = aWorkflowOf(owner);

		MvcTestResult withoutAccess = make(other, workflow, name);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult ofAnUnknownKey = make(other, workflow, name);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
		assertThatNothingIsStored();
	}

	@Test
	void makeGivesWorkflowNotFoundAndKeepsNothingWhenTheWorkflowBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		StoredWorkflows.setField(mongo, workflow, "tenantId", "another-tenant");

		MvcTestResult ofTheOwner = make(owner, workflow, NAME);
		MvcTestResult ofTheTenantAdmin = make(anAdmin(), workflow, NAME);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThatNothingIsStored();
	}

	/// The write of the webhook key comes before the write of the webhook, so the access can change between them.
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "view, FORBIDDEN, " + ACCESS_DENIED, "none, NOT_FOUND, " + WORKFLOW_NOT_FOUND })
	void makeKeepsNoWebhookWhenTheSenderLosesEditDirectlyBeforeTheWrite(String newLevel, HttpStatus status,
			String code) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		AtomicBoolean otherWrite = afterTheWriteOfTheWebhookKey(() -> share(owner, workflow, editor, newLevel));

		MvcTestResult make = make(editor, workflow, NAME);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(make, status, code);
		assertThat(storedWebhooks()).as("the stored webhooks").isZero();
	}

	@ParameterizedTest(name = "the sender is the owner: {0}")
	@ValueSource(booleans = { true, false })
	void makeKeepsNoWebhookWhenTheSenderIsLockedDirectlyBeforeTheWrite(boolean senderIsTheOwner) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		LoggedInUser sender = senderIsTheOwner ? owner : editor;
		AtomicBoolean otherWrite = afterTheWriteOfTheWebhookKey(() -> lock(defaultAdmin, sender));

		MvcTestResult make = make(sender, workflow, NAME);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedWebhooks()).as("the stored webhooks").isZero();
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, view", "true, view", "false, execute" })
	void readGivesTheWebhookWithoutTheAccessKeyWhenTheSenderHasNoRoleAndViewOrHigher(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = withoutARole();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, everyone ? null : reader, level);
		MvcTestResult make = make(owner, workflow, NAME);
		String key = WebhookRequests.keyOf(make);
		String accessKey = WebhookRequests.accessKeyOf(make);

		MvcTestResult read = read(reader, key);

		Map<String, @Nullable Object> expected = new HashMap<>(WebhookRequests.fieldsOf(read(owner, key)));
		assertThat(expected).as("the read of the owner").containsEntry("access", "admin").containsEntry("key", key);
		expected.put("access", level);
		assertThat(LoginRequests.bodyOf(read).contains(accessKey)).as("the access key in the read").isFalse();
		assertThat(WebhookRequests.fieldsOf(read)).as("the read of the reader").isEqualTo(expected);
	}

	@Test
	void readGivesTheResponseOfAnUnknownWebhookKeyWhenTheSenderHasNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = WebhookRequests.keyOf(make(owner, aWorkflowOf(owner), NAME));

		MvcTestResult withoutAccess = read(other, key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		assertThat(mongo.getCollection(WEBHOOKS).deleteMany(new Document()).getDeletedCount())
			.as("the removed webhooks").isEqualTo(1L);
		MvcTestResult ofAnUnknownKey = read(other, key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	/// A crash can leave a webhook without its workflow.
	@Test
	void readGivesWebhookNotFoundWhenTheWorkflowOfTheWebhookIsMissing() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String key = WebhookRequests.keyOf(make(owner, workflow, NAME));
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
			.deleteOne(new Document("_id", workflow))
			.getDeletedCount()).as("the removed workflows").isEqualTo(1L);

		MvcTestResult ofTheOwner = read(owner, key);
		MvcTestResult ofTheTenantAdmin = read(anAdmin(), key);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
	}

	@Test
	void readGivesWebhookNotFoundWhenTheWebhookBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String key = WebhookRequests.keyOf(make(owner, aWorkflowOf(owner), NAME));
		assertThat(mongo.getCollection(WEBHOOKS)
			.updateMany(new Document(), new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount()).as("the webhooks of the other tenant").isEqualTo(1L);

		MvcTestResult ofTheOwner = read(owner, key);
		MvcTestResult ofTheTenantAdmin = read(anAdmin(), key);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeChangesTheWebhookWhenTheSenderHasNoRoleAndEveryoneHasEdit(WebhookWrite write) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, null, "edit");
		String key = aWebhookOf(owner, workflow);
		List<Document> before = storedDocuments();

		MvcTestResult response = write.send(mvc, withoutARole().sessionJwt(), key);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(storedDocuments()).as("the stored documents").isNotEqualTo(before);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeChangesTheWebhookWhenTheTenantAdminHasNoAclEntry(WebhookWrite write) {
		LoggedInUser owner = aMember();
		String key = aWebhookOf(owner, aWorkflowOf(owner));
		List<Document> before = storedDocuments();

		MvcTestResult response = write.send(mvc, anAdmin().sessionJwt(), key);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(storedDocuments()).as("the stored documents").isNotEqualTo(before);
	}

	@ParameterizedTest(name = "{0}, {1}")
	@MethodSource("writesWithALevelBelowEdit")
	void writeGivesAccessDeniedAndChangesNothingWhenTheSenderHasNoEdit(WebhookWrite write, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, reader, level);
		String key = aWebhookOf(owner, workflow);
		List<Document> before = storedDocuments();

		MvcTestResult response = write.send(mvc, reader.sessionJwt(), key);

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedDocuments()).as("the stored documents").isEqualTo(before);
	}

	static Stream<Arguments> writesWithALevelBelowEdit() {
		return eachWriteWith("view", "execute");
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesTheResponseOfAnUnknownWebhookKeyAndChangesNothingWhenTheSenderHasNoAccess(WebhookWrite write) {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = aWebhookOf(owner, aWorkflowOf(owner));
		List<Document> before = storedDocuments();

		MvcTestResult withoutAccess = write.send(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		assertThat(storedDocuments()).as("the stored documents").isEqualTo(before);
		removeEachWebhook();
		MvcTestResult ofAnUnknownKey = write.send(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesWebhookNotFoundWhenTheWorkflowOfTheWebhookIsMissing(WebhookWrite write) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String key = aWebhookOf(owner, workflow);
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
			.deleteOne(new Document("_id", workflow))
			.getDeletedCount()).as("the removed workflows").isEqualTo(1L);

		MvcTestResult ofTheOwner = write.send(mvc, owner.sessionJwt(), key);
		MvcTestResult ofTheTenantAdmin = write.send(mvc, anAdmin().sessionJwt(), key);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesWebhookNotFoundAndChangesNothingWhenTheWebhookBelongsToAnotherTenant(WebhookWrite write) {
		LoggedInUser owner = aMember();
		String key = aWebhookOf(owner, aWorkflowOf(owner));
		for (String collection : List.of(WEBHOOKS, WEBHOOK_TENANTS)) {
			assertThat(mongo.getCollection(collection)
				.updateMany(new Document(), new Document("$set", new Document("tenantId", "another-tenant")))
				.getModifiedCount()).as("the documents of the other tenant in %s", collection).isEqualTo(1L);
		}
		List<Document> before = storedDocuments();

		MvcTestResult ofTheOwner = write.send(mvc, owner.sessionJwt(), key);
		MvcTestResult ofTheTenantAdmin = write.send(mvc, anAdmin().sessionJwt(), key);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND);
		assertThat(storedDocuments()).as("the stored documents").isEqualTo(before);
	}

	/// The session JWT of the sender has the role `ADMIN` until it expires.
	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesAccessDeniedAndChangesNothingWhenOnlyTheSessionJwtHasTheRoleAdmin(WebhookWrite write) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = anAdmin();
		String key = aWebhookOf(owner, aWorkflowOf(owner));
		List<Document> before = storedDocuments();
		change(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender, "{\"roles\": [\"MEMBER\"]}");

		MvcTestResult response = write.send(mvc, sender.sessionJwt(), key);

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedDocuments()).as("the stored documents").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}, {1}")
	@MethodSource("writesWithTheLevelAfterTheLoss")
	void writeChangesNothingWhenTheSenderLosesEditBeforeTheWrite(WebhookWrite write, String newLevel,
			HttpStatus status, String code) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		String key = aWebhookOf(owner, workflow);
		List<Document> before = storedDocuments();
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, 1,
				() -> share(owner, workflow, editor, newLevel));

		MvcTestResult response = write.send(mvc, editor.sessionJwt(), key);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(response, status, code);
		assertThat(storedDocuments()).as("the stored documents").isEqualTo(before);
	}

	static Stream<Arguments> writesWithTheLevelAfterTheLoss() {
		return Stream.of(WebhookWrite.values())
			.flatMap(write -> Stream.of(arguments(write, "view", HttpStatus.FORBIDDEN, ACCESS_DENIED),
					arguments(write, "none", HttpStatus.NOT_FOUND, WEBHOOK_NOT_FOUND)));
	}

	@ParameterizedTest(name = "{0}, the sender is the owner: {1}")
	@MethodSource("writesOfTheOwnerAndOfAnEditor")
	void writeGivesAccessDeniedAndChangesNothingWhenTheSenderIsLockedBeforeTheWrite(WebhookWrite write,
			boolean senderIsTheOwner) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		String key = aWebhookOf(owner, workflow);
		List<Document> before = storedDocuments();
		LoggedInUser sender = senderIsTheOwner ? owner : editor;
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, 1, () -> lock(defaultAdmin, sender));

		MvcTestResult response = write.send(mvc, sender.sessionJwt(), key);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedDocuments()).as("the stored documents").isEqualTo(before);
	}

	static Stream<Arguments> writesOfTheOwnerAndOfAnEditor() {
		return eachWriteWith(true, false);
	}

	private static Stream<Arguments> eachWriteWith(Object... values) {
		return Stream.of(WebhookWrite.values())
			.flatMap(write -> Stream.of(values).map(value -> arguments(write, value)));
	}

	/// Runs the other request 1 time. It runs on another thread, so that the login of the make stays as it is.
	private AtomicBoolean afterTheWriteOfTheWebhookKey(Runnable otherRequest) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(write -> {
			Object written = write.callRealMethod();
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(otherRequest).join();
			}
			return written;
		}).given(webhookTenants).keepIfNew(any(), any());
		return done;
	}

	private MvcTestResult make(LoggedInUser sender, String workflow, String name) {
		return WebhookRequests.make(mvc, sender.sessionJwt(), WebhookRequests.makeBody(workflow, name));
	}

	private MvcTestResult read(LoggedInUser reader, String key) {
		return WebhookRequests.read(mvc, reader.sessionJwt(), key);
	}

	private void assertThatNothingIsStored() {
		assertThat(storedWebhooks()).as("the stored webhooks").isZero();
		assertThat(mongo.getCollection(WEBHOOK_TENANTS).countDocuments()).as("the webhook keys of the installation")
			.isZero();
	}

	private String aWebhookOf(LoggedInUser owner, String workflow) {
		return WebhookRequests.keyOf(make(owner, workflow, NAME));
	}

	private List<Document> storedDocuments() {
		List<Document> stored = mongo.getCollection(WEBHOOKS).find().into(new ArrayList<>());
		return mongo.getCollection(WEBHOOK_TENANTS).find().into(stored);
	}

	private long storedWebhooks() {
		return mongo.getCollection(WEBHOOKS).countDocuments();
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withoutARequest().toString()));
	}

	/// For each OpenCelium user when `user` is null.
	private void share(LoggedInUser owner, String workflow, @Nullable LoggedInUser user, String level) {
		String body = user == null ? InvokerRequests.shareWithEveryoneBody(level)
				: InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private void lock(String sessionJwtOfTheAdmin, LoggedInUser user) {
		change(sessionJwtOfTheAdmin, user, LOCK);
	}

	private void change(String sessionJwtOfTheAdmin, LoggedInUser user, String change) {
		assertThat(UserRequests.change(mvc, sessionJwtOfTheAdmin, user.userId(), change))
			.as("the change of the OpenCelium user").hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser withoutARole() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

}
