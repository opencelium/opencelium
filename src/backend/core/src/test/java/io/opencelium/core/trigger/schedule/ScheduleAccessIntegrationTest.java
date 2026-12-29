package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.util.HashMap;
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
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleAccessIntegrationTest {

	private static final String SCHEDULES = "schedules";

	private static final String EACH_NIGHT = "0 30 2 * * *";

	private static final String INCORRECT_RULE = "0 30 2 * *";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String WORKFLOW_NOT_FOUND = "workflow-not-found";

	private static final String SCHEDULE_NOT_FOUND = "schedule-not-found";

	private static final String LOCK = "{\"locked\": true}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleAccessIntegrationTest.class, () -> dataDir);
	}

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
	void removeEachSchedule() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, edit", "false, delete", "false, admin", "true, edit", "true, delete" })
	void makeGivesStatus201WhenTheSenderHasNoRoleAndEditOrHigher(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = withoutARole();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, everyone ? null : editor, level);

		MvcTestResult make = make(editor, workflow, EACH_NIGHT);

		MvcTestResult read = read(editor, ScheduleRequests.keyOf(make));
		assertThat(ScheduleRequests.fieldsOf(read)).containsEntry("access", level);
	}

	@Test
	void makeGivesStatus201WhenTheTenantAdminHasNoAclEntry() {
		LoggedInUser admin = anAdmin();
		String workflow = aWorkflowOf(aMember());

		MvcTestResult make = make(admin, workflow, EACH_NIGHT);

		MvcTestResult read = read(admin, ScheduleRequests.keyOf(make));
		assertThat(ScheduleRequests.fieldsOf(read)).containsEntry("access", "admin");
	}

	/// The access comes before the rule, so an incorrect rule gives the same response.
	@ParameterizedTest(name = "for everyone: {0}, {1}, {2}")
	@CsvSource({ "false, view, " + EACH_NIGHT, "true, view, " + EACH_NIGHT, "false, execute, " + EACH_NIGHT,
			"false, view, " + INCORRECT_RULE })
	void makeGivesAccessDeniedAndKeepsNothingWhenTheSenderHasNoEdit(boolean everyone, String level, String cron) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, everyone ? null : reader, level);

		MvcTestResult make = make(reader, workflow, cron);

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, view", "true, view", "false, execute" })
	void readGivesTheScheduleOfTheOwnerWhenTheSenderHasNoRoleAndViewOrHigher(boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = withoutARole();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, everyone ? null : reader, level);
		String key = ScheduleRequests.keyOf(make(owner, workflow, EACH_NIGHT));

		MvcTestResult read = read(reader, key);

		Map<String, @Nullable Object> expected = new HashMap<>(ScheduleRequests.fieldsOf(read(owner, key)));
		assertThat(expected).as("the read of the owner").containsEntry("access", "admin").containsEntry("key", key);
		expected.put("access", level);
		assertThat(ScheduleRequests.fieldsOf(read)).as("the read of the reader").isEqualTo(expected);
	}

	/// The access comes before the rule, so an incorrect rule must not show that the workflow exists.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { EACH_NIGHT, INCORRECT_RULE })
	void makeGivesTheResponseOfAnUnknownWorkflowKeyWhenTheSenderHasNoAccess(String cron) {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = aWorkflowOf(owner);

		MvcTestResult withoutAccess = make(other, workflow, cron);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertDeleted(owner, workflow);
		MvcTestResult ofAnUnknownKey = make(other, workflow, cron);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	@Test
	void readGivesTheResponseOfAnUnknownScheduleKeyWhenTheSenderHasNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = ScheduleRequests.keyOf(make(owner, aWorkflowOf(owner), EACH_NIGHT));

		MvcTestResult withoutAccess = read(other, key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		assertThat(mongo.getCollection(SCHEDULES).deleteMany(new Document()).getDeletedCount())
			.as("the removed schedules").isEqualTo(1L);
		MvcTestResult ofAnUnknownKey = read(other, key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	@Test
	void readGivesScheduleNotFoundWhenTheWorkflowOfTheScheduleIsMissing() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String key = ScheduleRequests.keyOf(make(owner, workflow, EACH_NIGHT));
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
			.deleteOne(new Document("_id", workflow))
			.getDeletedCount()).as("the removed workflows").isEqualTo(1L);

		MvcTestResult ofTheOwner = read(owner, key);
		MvcTestResult ofTheTenantAdmin = read(anAdmin(), key);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
	}

	@Test
	void readGivesScheduleNotFoundWhenTheScheduleBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String key = ScheduleRequests.keyOf(make(owner, aWorkflowOf(owner), EACH_NIGHT));
		assertThat(mongo.getCollection(SCHEDULES)
			.updateMany(new Document(), new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount()).as("the schedules of the other tenant").isEqualTo(1L);

		MvcTestResult ofTheOwner = read(owner, key);
		MvcTestResult ofTheTenantAdmin = read(anAdmin(), key);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
	}

	@Test
	void makeGivesWorkflowNotFoundAndKeepsNothingWhenTheWorkflowBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		StoredWorkflows.setField(mongo, workflow, "tenantId", "another-tenant");

		MvcTestResult ofTheOwner = make(owner, workflow, EACH_NIGHT);
		MvcTestResult ofTheTenantAdmin = make(anAdmin(), workflow, EACH_NIGHT);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	/// The session JWT stays valid after the delete, and the ACL entry for everyone still gives `edit`.
	@Test
	void makeGivesStatus401WithoutABodyAndKeepsNothingWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, null, "edit");
		delete(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender);

		MvcTestResult make = make(sender, workflow, EACH_NIGHT);

		assertThat(make).hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	/// The session JWT of the sender has the role `ADMIN` until it expires.
	@ParameterizedTest(name = "the change of the sender: {0}, an ACL entry with edit: {1}")
	@MethodSource("changesOfATenantAdmin")
	void makeGivesAccessDeniedAndKeepsNothingWhenOnlyTheSessionJwtHasTheRoleAdmin(String changeOfTheSender,
			boolean shared) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = anAdmin();
		String workflow = aWorkflowOf(owner);
		if (shared) {
			share(owner, workflow, sender, "edit");
		}
		change(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender, changeOfTheSender);

		MvcTestResult make = make(sender, workflow, EACH_NIGHT);

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	static Stream<Arguments> changesOfATenantAdmin() {
		return Stream.of(LOCK, NO_ADMIN_ROLE)
			.flatMap(change -> Stream.of(false, true).map(shared -> arguments(change, shared)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "view, FORBIDDEN, " + ACCESS_DENIED, "none, NOT_FOUND, " + WORKFLOW_NOT_FOUND })
	void makeKeepsNothingWhenTheSenderLosesEditBeforeTheWrite(String newLevel, HttpStatus status, String code) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		AtomicBoolean otherWrite = afterTheFirstExamination(() -> share(owner, workflow, editor, newLevel));

		MvcTestResult make = make(editor, workflow, EACH_NIGHT);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(make, status, code);
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { LOCK, NO_ADMIN_ROLE })
	void makeGivesAccessDeniedAndKeepsNothingWhenTheTenantAdminIsLockedOrLosesItsRoleBeforeTheWrite(
			String changeOfTheAdmin) {
		LoggedInUser admin = anAdmin();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = aWorkflowOf(aMember());
		AtomicBoolean otherWrite = afterTheFirstExamination(() -> change(defaultAdmin, admin, changeOfTheAdmin));

		MvcTestResult make = make(admin, workflow, EACH_NIGHT);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	@Test
	void makeGivesStatus401AndKeepsNothingWhenTheSenderIsDeletedBeforeTheWriteAndEveryoneHasEdit() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, null, "edit");
		AtomicBoolean otherWrite = afterTheFirstExamination(() -> delete(defaultAdmin, sender));

		MvcTestResult make = make(sender, workflow, EACH_NIGHT);

		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(make).hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	/// The other write runs on another thread, so that the login of the make stays as it is.
	private AtomicBoolean afterTheFirstExamination(Runnable otherWrite) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(invocation -> {
			Object found = invocation.callRealMethod();
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(otherWrite).join();
			}
			return found;
		}).given(workflows).find(any(), any(), any());
		return done;
	}

	private MvcTestResult make(LoggedInUser sender, String workflow, String cron) {
		return ScheduleRequests.make(mvc, sender.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each night", cron, true));
	}

	private MvcTestResult read(LoggedInUser reader, String key) {
		return ScheduleRequests.read(mvc, reader.sessionJwt(), key);
	}

	private long storedSchedules() {
		return mongo.getCollection(SCHEDULES).countDocuments();
	}

	private String aWorkflowOf(LoggedInUser owner) {
		String workflow = WorkflowFixture.withSettings("{ \"timeZone\": \"Europe/Berlin\" }").toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	/// For each OpenCelium user when `user` is null.
	private void share(LoggedInUser owner, String workflow, @Nullable LoggedInUser user, String level) {
		String body = user == null ? InvokerRequests.shareWithEveryoneBody(level)
				: InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private void assertDeleted(LoggedInUser owner, String workflow) {
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	private void change(String sessionJwtOfTheAdmin, LoggedInUser user, String body) {
		assertThat(UserRequests.change(mvc, sessionJwtOfTheAdmin, user.userId(), body))
			.as("the change of the OpenCelium user").hasStatusOk();
	}

	private void delete(String sessionJwtOfTheAdmin, LoggedInUser user) {
		assertThat(UserRequests.delete(mvc, sessionJwtOfTheAdmin, user.userId()))
			.as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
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
