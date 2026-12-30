package io.opencelium.core.trigger.schedule;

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

	@MockitoSpyBean
	ScheduleRepository schedules;

	@MockitoSpyBean
	EarliestNextTimes earliestNextTimes;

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

	@ParameterizedTest(name = "the sender is the owner: {0}")
	@ValueSource(booleans = { true, false })
	void makeGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLocked(boolean senderIsTheOwner) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		LoggedInUser sender = senderIsTheOwner ? owner : editor;
		change(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender, LOCK);

		MvcTestResult make = make(sender, workflow, EACH_NIGHT);

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	@ParameterizedTest(name = "the sender is the owner: {0}")
	@ValueSource(booleans = { true, false })
	void makeGivesAccessDeniedAndKeepsNothingWhenTheSenderIsLockedBeforeTheWrite(boolean senderIsTheOwner) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		LoggedInUser sender = senderIsTheOwner ? owner : editor;
		AtomicBoolean otherWrite = afterTheFirstExamination(() -> change(defaultAdmin, sender, LOCK));

		MvcTestResult make = make(sender, workflow, EACH_NIGHT);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	@Test
	void readGivesAccessDeniedWhenTheSenderWithViewIsLocked() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, reader, "view");
		String key = aScheduleOf(owner, workflow);
		change(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), reader, LOCK);

		LoginRequests.assertProblem(read(reader, key), HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeChangesTheScheduleWhenTheSenderHasNoRoleAndEveryoneHasEdit(ScheduleWrite write) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, null, "edit");
		String key = aScheduleOf(owner, workflow);

		MvcTestResult response = write.send(mvc, withoutARole().sessionJwt(), key);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(schedulesThatAreOn()).as("the schedules that are on").isZero();
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeChangesTheScheduleWhenTheTenantAdminHasNoAclEntry(ScheduleWrite write) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));

		MvcTestResult response = write.send(mvc, anAdmin().sessionJwt(), key);

		assertThat(response).hasStatus2xxSuccessful();
		assertThat(schedulesThatAreOn()).as("the schedules that are on").isZero();
	}

	@ParameterizedTest(name = "{0}, {1}")
	@MethodSource("writesWithALevelBelowEdit")
	void writeGivesAccessDeniedAndChangesNothingWhenTheSenderHasNoEdit(ScheduleWrite write, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, reader, level);
		String key = aScheduleOf(owner, workflow);
		List<Document> before = scheduleDocuments();

		MvcTestResult response = write.send(mvc, reader.sessionJwt(), key);

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	static Stream<Arguments> writesWithALevelBelowEdit() {
		return eachWriteWith("view", "execute");
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesTheResponseOfAnUnknownScheduleKeyAndChangesNothingWhenTheSenderHasNoAccess(ScheduleWrite write) {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));
		List<Document> before = scheduleDocuments();

		MvcTestResult withoutAccess = write.send(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
		removeEachSchedule();
		MvcTestResult ofAnUnknownKey = write.send(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesScheduleNotFoundWhenTheWorkflowOfTheScheduleIsMissing(ScheduleWrite write) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		String key = aScheduleOf(owner, workflow);
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
			.deleteOne(new Document("_id", workflow))
			.getDeletedCount()).as("the removed workflows").isEqualTo(1L);

		MvcTestResult ofTheOwner = write.send(mvc, owner.sessionJwt(), key);
		MvcTestResult ofTheTenantAdmin = write.send(mvc, anAdmin().sessionJwt(), key);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesScheduleNotFoundAndChangesNothingWhenTheScheduleBelongsToAnotherTenant(ScheduleWrite write) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));
		assertThat(mongo.getCollection(SCHEDULES)
			.updateMany(new Document(), new Document("$set", new Document("tenantId", "another-tenant")))
			.getModifiedCount()).as("the schedules of the other tenant").isEqualTo(1L);
		List<Document> before = scheduleDocuments();

		MvcTestResult ofTheOwner = write.send(mvc, owner.sessionJwt(), key);
		MvcTestResult ofTheTenantAdmin = write.send(mvc, anAdmin().sessionJwt(), key);

		LoginRequests.assertProblem(ofTheOwner, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		LoginRequests.assertProblem(ofTheTenantAdmin, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// The session JWT stays valid after the delete, and the ACL entry for everyone still gives `edit`.
	@ParameterizedTest(name = "{0}")
	@EnumSource
	void writeGivesStatus401WithoutABodyAndChangesNothingWhenTheSenderWasDeletedAfterItsLogin(ScheduleWrite write) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, null, "edit");
		String key = aScheduleOf(owner, workflow);
		List<Document> before = scheduleDocuments();
		delete(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender);

		MvcTestResult response = write.send(mvc, sender.sessionJwt(), key);

		assertThat(response).hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// The session JWT of the sender has the role `ADMIN` until it expires.
	@ParameterizedTest(name = "{0}, an ACL entry with edit: {1}")
	@MethodSource("writesWithAndWithoutAnAclEntry")
	void writeGivesAccessDeniedAndChangesNothingWhenOnlyTheSessionJwtHasTheRoleAdmin(ScheduleWrite write,
			boolean shared) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = anAdmin();
		String workflow = aWorkflowOf(owner);
		if (shared) {
			share(owner, workflow, sender, "edit");
		}
		String key = aScheduleOf(owner, workflow);
		List<Document> before = scheduleDocuments();
		change(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender, NO_ADMIN_ROLE);

		MvcTestResult response = write.send(mvc, sender.sessionJwt(), key);

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	static Stream<Arguments> writesWithAndWithoutAnAclEntry() {
		return eachWriteWith(false, true);
	}

	@ParameterizedTest(name = "{0}, the sender is the owner: {1}")
	@MethodSource("writesOfTheOwnerAndOfAnEditor")
	void writeGivesAccessDeniedAndChangesNothingWhenTheSenderIsLocked(ScheduleWrite write, boolean senderIsTheOwner) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		String key = aScheduleOf(owner, workflow);
		List<Document> before = scheduleDocuments();
		LoggedInUser sender = senderIsTheOwner ? owner : editor;
		change(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), sender, LOCK);

		MvcTestResult response = write.send(mvc, sender.sessionJwt(), key);

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}")
	@EnumSource(names = { "SWITCH_LIST", "DELETE_LIST" })
	void writeGivesAccessDeniedForAnUnknownKeyOfAListWhenTheSenderIsLocked(ScheduleWrite write) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowOf(owner));
		List<Document> before = scheduleDocuments();
		change(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), owner, LOCK);

		MvcTestResult response = write.send(mvc, owner.sessionJwt(), key, "7c20e1");

		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}, the sender is the owner: {1}")
	@MethodSource("writesOfTheOwnerAndOfAnEditor")
	void writeGivesAccessDeniedAndChangesNothingWhenTheSenderIsLockedBeforeTheWrite(ScheduleWrite write,
			boolean senderIsTheOwner) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		String key = aScheduleOf(owner, workflow);
		List<Document> before = scheduleDocuments();
		LoggedInUser sender = senderIsTheOwner ? owner : editor;
		AtomicBoolean otherWrite = afterTheFirstExamination(() -> change(defaultAdmin, sender, LOCK));

		MvcTestResult response = write.send(mvc, sender.sessionJwt(), key);

		assertThat(otherWrite).as("the other write ran").isTrue();
		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	static Stream<Arguments> writesOfTheOwnerAndOfAnEditor() {
		return eachWriteWith(true, false);
	}

	@ParameterizedTest(name = "{0}, {1}")
	@MethodSource("writesWithTheLevelAfterTheLoss")
	void writeChangesNothingWhenTheSenderLosesEditBeforeTheWrite(ScheduleWrite write, String newLevel,
			HttpStatus status, String code) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		share(owner, workflow, editor, "edit");
		String key = aScheduleOf(owner, workflow);
		List<Document> before = scheduleDocuments();
		AtomicBoolean otherWrite = afterTheFirstExamination(() -> share(owner, workflow, editor, newLevel));

		MvcTestResult response = write.send(mvc, editor.sessionJwt(), key);

		assertThat(otherWrite).as("the other write ran").isTrue();
		write.assertRefused(response, status, code, key);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	static Stream<Arguments> writesWithTheLevelAfterTheLoss() {
		return Stream.of(ScheduleWrite.values())
			.flatMap(write -> Stream.of(arguments(write, "view", HttpStatus.FORBIDDEN, ACCESS_DENIED),
					arguments(write, "none", HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND)));
	}

	/// The other write waits for the examination of the 2 workflows. Thus the test also fails when core writes 1
	/// schedule before it examines the workflow of the other one.
	@ParameterizedTest(name = "{0}, the workflow of the first key: {1}")
	@MethodSource("writesOfAListWithTheLostWorkflow")
	void writeChangesNoScheduleOfTheListWhenTheSenderLosesEditOn1Of2WorkflowsBeforeTheWrite(ScheduleWrite write,
			boolean ofTheFirstKey) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String first = aWorkflowOf(owner);
		String second = aWorkflowOf(owner, "Sync orders");
		share(owner, first, editor, "edit");
		share(owner, second, editor, "edit");
		String firstKey = aScheduleOf(owner, first);
		String secondKey = aScheduleOf(owner, second);
		List<Document> before = scheduleDocuments();
		String lost = ofTheFirstKey ? first : second;
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, 1,
				() -> share(owner, lost, editor, "view"), first, second);

		MvcTestResult response = write.send(mvc, editor.sessionJwt(), firstKey, secondKey);

		assertThat(otherWrite).as("the other write ran").isTrue();
		write.assertRefused(response, HttpStatus.FORBIDDEN, ACCESS_DENIED, ofTheFirstKey ? firstKey : secondKey);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	static Stream<Arguments> writesOfAListWithTheLostWorkflow() {
		return Stream.of(ScheduleWrite.SWITCH_LIST, ScheduleWrite.DELETE_LIST)
			.flatMap(write -> Stream.of(true, false).map(ofTheFirstKey -> arguments(write, ofTheFirstKey)));
	}

	@ParameterizedTest(name = "everyone has edit: {0}")
	@ValueSource(booleans = { true, false })
	void switchListLeavesTheScheduleOffWhenTheOwnerIsDeletedDirectlyBeforeTheWrite(boolean everyoneHasEdit) {
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = aScheduleOf(owner, aWorkflowOf(owner, everyoneHasEdit));
		AtomicBoolean move = beforeTheFirstWrite(() -> delete(defaultAdmin, owner, newOwner));

		MvcTestResult response = switchOn(owner, key);

		assertThat(move).as("the delete of the owner ran").isTrue();
		assertOff(newOwner, key);
		assertRefusedAfterTheMove(response, everyoneHasEdit);
	}

	/// Only a write that gives a next time writes the list of the next times, between the examination and the schedule.
	@ParameterizedTest(name = "a switch-on: {0}")
	@ValueSource(booleans = { true, false })
	void writeGivesAccessDeniedAndChangesNothingWhenTheSenderIsLockedDuringTheWriteOfTheNextTime(boolean switchOn) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = sharedWith(owner, aWorkflowOf(owner), editor);
		String key = switchOn ? aScheduleThatIsOffOf(owner, workflow) : aScheduleOf(owner, workflow);
		List<Document> before = scheduleDocuments();
		AtomicBoolean lock = duringTheWriteOfTheNextTime(() -> change(defaultAdmin, editor, LOCK));

		MvcTestResult response = switchOn ? switchOn(editor, key)
				: ScheduleRequests.change(mvc, editor.sessionJwt(), key, "{\"cron\": \"0 0 8 * * *\"}");

		assertThat(lock).as("the lock of the sender ran").isTrue();
		LoginRequests.assertProblem(response, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// The schedule is off before the move, so the move does not write it, and only the examination shows the new owner.
	@ParameterizedTest(name = "everyone has edit: {0}")
	@ValueSource(booleans = { true, false })
	void switchListLeavesAScheduleThatIsOffWhenTheOwnerIsDeletedDuringTheWriteOfTheNextTime(boolean everyoneHasEdit) {
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = aScheduleThatIsOffOf(owner, aWorkflowOf(owner, everyoneHasEdit));
		AtomicBoolean move = duringTheWriteOfTheNextTime(() -> delete(defaultAdmin, owner, newOwner));

		MvcTestResult response = switchOn(owner, key);

		assertThat(move).as("the delete of the owner ran").isTrue();
		assertOff(newOwner, key);
		assertRefusedAfterTheMove(response, everyoneHasEdit);
	}

	@ParameterizedTest(name = "everyone has edit: {0}")
	@ValueSource(booleans = { true, false })
	void changeLeavesTheScheduleOffWhenTheOwnerIsDeletedDirectlyBeforeTheWrite(boolean everyoneHasEdit) {
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = aScheduleOf(owner, aWorkflowOf(owner, everyoneHasEdit));
		AtomicBoolean move = beforeTheFirstWrite(() -> delete(defaultAdmin, owner, newOwner));

		MvcTestResult response = ScheduleRequests.change(mvc, owner.sessionJwt(), key,
				"{\"cron\": \"0 0 8 * * *\", \"enabled\": true}");

		assertThat(move).as("the delete of the owner ran").isTrue();
		assertOff(newOwner, key);
		assertRefusedAfterTheMove(response, everyoneHasEdit);
	}

	@ParameterizedTest(name = "everyone has edit: {0}")
	@ValueSource(booleans = { true, false })
	void switchListLeavesEachScheduleOffWhenTheOwnerIsDeletedDirectlyAfterTheFirstWrite(boolean everyoneHasEdit) {
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = aWorkflowOf(owner, everyoneHasEdit);
		String first = aScheduleThatIsOffOf(owner, workflow);
		String second = aScheduleThatIsOffOf(owner, workflow);
		AtomicBoolean move = afterTheFirstWrite(() -> delete(defaultAdmin, owner, newOwner));

		MvcTestResult response = switchOn(owner, first, second);

		assertThat(move).as("the delete of the owner ran").isTrue();
		assertOff(newOwner, first);
		assertOff(newOwner, second);
		// Without the access, the second schedule counts as one that another request deleted in between.
		assertThat(response).hasStatus(everyoneHasEdit ? HttpStatus.UNAUTHORIZED : HttpStatus.NO_CONTENT);
	}

	@Test
	void switchListKeepsTheFirstWriteAndNamesTheOtherScheduleWhenTheSenderLosesEditBetweenThe2Writes() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String second = aWorkflowOf(owner, "Sync orders");
		String firstKey = aScheduleOf(owner, sharedWith(owner, aWorkflowOf(owner), editor));
		String secondKey = aScheduleOf(owner, sharedWith(owner, second, editor));
		AtomicBoolean otherWrite = afterTheFirstWrite(() -> share(owner, second, editor, "view"));

		MvcTestResult response = switchOff(editor, firstKey, secondKey);

		assertThat(otherWrite).as("the other write ran").isTrue();
		ScheduleWrite.SWITCH_LIST.assertRefused(response, HttpStatus.FORBIDDEN, ACCESS_DENIED, secondKey);
		assertThat(ScheduleRequests.fieldsOf(read(owner, firstKey))).containsEntry("enabled", false);
		assertThat(ScheduleRequests.fieldsOf(read(owner, secondKey))).containsEntry("enabled", true);
	}

	@Test
	void switchListSkipsTheOtherScheduleWhenTheSenderLosesTheAccessBetweenThe2Writes() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String second = aWorkflowOf(owner, "Sync orders");
		String firstKey = aScheduleOf(owner, sharedWith(owner, aWorkflowOf(owner), editor));
		String secondKey = aScheduleOf(owner, sharedWith(owner, second, editor));
		AtomicBoolean otherWrite = afterTheFirstWrite(() -> share(owner, second, editor, "none"));

		MvcTestResult response = switchOff(editor, firstKey, secondKey);

		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(response).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(ScheduleRequests.fieldsOf(read(owner, firstKey))).containsEntry("enabled", false);
		assertThat(ScheduleRequests.fieldsOf(read(owner, secondKey))).containsEntry("enabled", true);
	}

	private static Stream<Arguments> eachWriteWith(Object... values) {
		return Stream.of(ScheduleWrite.values())
			.flatMap(write -> Stream.of(values).map(value -> arguments(write, value)));
	}

	private AtomicBoolean afterTheFirstExamination(Runnable otherWrite) {
		return OtherWrite.afterExaminations(workflows, 1, otherWrite);
	}

	/// The other request runs on another thread, so that the login of the first one stays as it is.
	private AtomicBoolean beforeTheFirstWrite(Runnable otherRequest) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(write -> {
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(otherRequest).join();
			}
			return write.callRealMethod();
		}).given(schedules).update(any(), any());
		return done;
	}

	private AtomicBoolean duringTheWriteOfTheNextTime(Runnable otherRequest) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(write -> {
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(otherRequest).join();
			}
			return write.callRealMethod();
		}).given(earliestNextTimes).keepAround(any(), any());
		return done;
	}

	private AtomicBoolean afterTheFirstWrite(Runnable otherRequest) {
		AtomicBoolean done = new AtomicBoolean();
		willAnswer(write -> {
			Object written = write.callRealMethod();
			if (done.compareAndSet(false, true)) {
				CompletableFuture.runAsync(otherRequest).join();
			}
			return written;
		}).given(schedules).update(any(), any());
		return done;
	}

	/// Only the ACL entry for everyone still gives the deleted owner an access level. Without it, the workflow does not
	/// exist for the session JWT, which stays valid.
	private static void assertRefusedAfterTheMove(MvcTestResult response, boolean everyoneHasEdit) {
		if (everyoneHasEdit) {
			assertThat(response).hasStatus(HttpStatus.UNAUTHORIZED).bodyText().isEmpty();
		}
		else {
			LoginRequests.assertProblem(response, HttpStatus.NOT_FOUND, SCHEDULE_NOT_FOUND);
		}
	}

	private void assertOff(LoggedInUser reader, String key) {
		assertThat(ScheduleRequests.fieldsOf(read(reader, key))).as("the schedule of the new owner")
			.containsEntry("enabled", false)
			.containsEntry("nextRunAt", null)
			.containsEntry("cron", EACH_NIGHT);
	}

	private MvcTestResult switchOn(LoggedInUser sender, String... keys) {
		return ScheduleRequests.switchList(mvc, sender.sessionJwt(), ScheduleRequests.switchBody(true, keys));
	}

	private MvcTestResult switchOff(LoggedInUser sender, String... keys) {
		return ScheduleRequests.switchList(mvc, sender.sessionJwt(), ScheduleRequests.switchBody(false, keys));
	}

	private String sharedWith(LoggedInUser owner, String workflow, LoggedInUser editor) {
		share(owner, workflow, editor, "edit");
		return workflow;
	}

	private MvcTestResult make(LoggedInUser sender, String workflow, String cron) {
		return ScheduleRequests.make(mvc, sender.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each night", cron, true));
	}

	private MvcTestResult read(LoggedInUser reader, String key) {
		return ScheduleRequests.read(mvc, reader.sessionJwt(), key);
	}

	private String aScheduleOf(LoggedInUser owner, String workflow) {
		return ScheduleRequests.keyOf(make(owner, workflow, EACH_NIGHT));
	}

	private String aScheduleThatIsOffOf(LoggedInUser owner, String workflow) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each night", EACH_NIGHT, false)));
	}

	private long storedSchedules() {
		return mongo.getCollection(SCHEDULES).countDocuments();
	}

	private long schedulesThatAreOn() {
		return mongo.getCollection(SCHEDULES).countDocuments(new Document("enabled", true));
	}

	private List<Document> scheduleDocuments() {
		return mongo.getCollection(SCHEDULES).find().sort(new Document("_id", 1)).into(new ArrayList<>());
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return aWorkflowOf(owner, "Sync tickets");
	}

	private String aWorkflowOf(LoggedInUser owner, boolean everyoneHasEdit) {
		String workflow = aWorkflowOf(owner);
		if (everyoneHasEdit) {
			share(owner, workflow, null, "edit");
		}
		return workflow;
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withSettings("{ \"timeZone\": \"Europe/Berlin\" }")
			.put("name", name)
			.toString();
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

	private void delete(String sessionJwtOfTheAdmin, LoggedInUser user, LoggedInUser newOwner) {
		assertThat(UserRequests.delete(mvc, sessionJwtOfTheAdmin, user.userId(), newOwner.userId()))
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
