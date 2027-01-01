package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class WorkflowTemplateDeleteIntegrationTest {

	private static final String NOT_FOUND = "workflow-template-not-found";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String UNKNOWN_KEY = "no-such-template";

	private static final String LOCK = "{\"locked\": true}";

	private static final String UNLOCK = "{\"locked\": false}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateDeleteIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@MockitoSpyBean
	TenantDocuments documents;

	@Autowired
	TokenSignature signature;

	@Autowired
	StepBeforeTheBody body;

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@Test
	void deleteGivesNoContentAndKeepsTheWorkflowAndTheOtherWorkflowTemplateWhenTheOwnerDeletes1() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner);
		String key = makeFrom(owner, workflow, "Tickets to CMDB");
		String other = makeFrom(owner, workflow, "Tickets Berlin");
		Document workflowBefore = StoredWorkflows.workflow(mongo, workflow);
		Document otherBefore = WorkflowTemplateRequests.stored(mongo, other);

		MvcTestResult delete = delete(owner, key);

		assertDeleted(delete);
		assertGone(key);
		LoginRequests.assertProblem(WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
		LoginRequests.assertProblem(delete(owner, key), HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(WorkflowTemplateRequests.stored(mongo, other)).as("the other workflow template")
			.isEqualTo(otherBefore);
		assertThat(StoredWorkflows.workflow(mongo, workflow)).as("the workflow").isEqualTo(workflowBefore);
	}

	@Test
	void deleteGivesNoContentWhenIfMatchHasAnotherRevisionNumber() {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, "Tickets to CMDB");

		MvcTestResult delete = mvc.delete()
			.uri(WorkflowTemplateRequests.PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt())
			.header(HttpHeaders.IF_MATCH, "\"7\"")
			.exchange();

		assertDeleted(delete);
		assertGone(key);
	}

	@Test
	void makeKeepsTheNameWhenTheWorkflowTemplateWithTheNameWasDeleted() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner);
		assertDeleted(delete(owner, makeFrom(owner, workflow, "Tickets to CMDB")));

		assertThat(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.body("Tickets to CMDB", workflow).toString()))
			.hasStatus(HttpStatus.CREATED);
	}

	@Test
	void deleteListGivesNoContentAndKeepsEachWorkflowWhenTheOwnerDeletes2Of3() {
		LoggedInUser owner = aMember();
		String firstWorkflow = makeWorkflow(owner);
		String first = makeFrom(owner, firstWorkflow, "First");
		String second = makeTemplate(owner, "Second");
		String third = makeTemplate(owner, "Third");
		Document workflowBefore = StoredWorkflows.workflow(mongo, firstWorkflow);
		Document thirdBefore = WorkflowTemplateRequests.stored(mongo, third);

		MvcTestResult delete = deleteList(owner, first, second, first);

		assertDeleted(delete);
		assertGone(first);
		assertGone(second);
		assertThat(WorkflowTemplateRequests.stored(mongo, third)).as("the third workflow template")
			.isEqualTo(thirdBefore);
		assertThat(StoredWorkflows.workflow(mongo, firstWorkflow)).as("the workflow").isEqualTo(workflowBefore);
	}

	@Test
	void deleteGivesTheResponseOfAnUnknownKeyAndDeletesNothingWhenTheSenderHasNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String key = makeTemplate(owner, "Tickets to CMDB");
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult withoutAccess = delete(other, key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
		assertDeleted(delete(owner, key));
		MvcTestResult ofAnUnknownKey = delete(other, key);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	@Test
	void deleteListNamesOnlyTheKeysWithoutAccessAndDeletesNothingWhenTheListHasThem() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String own = makeTemplate(owner, "Tickets to CMDB");
		String ofTheOther = makeTemplate(other, "Tickets Berlin");
		Document ownBefore = WorkflowTemplateRequests.stored(mongo, own);
		Document otherBefore = WorkflowTemplateRequests.stored(mongo, ofTheOther);

		MvcTestResult delete = deleteList(owner, own, ofTheOther, UNKNOWN_KEY);

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(keysOf(delete)).containsExactlyInAnyOrder(ofTheOther, UNKNOWN_KEY);
		assertThat(WorkflowTemplateRequests.stored(mongo, own)).as("the workflow template of the sender")
			.isEqualTo(ownBefore);
		assertThat(WorkflowTemplateRequests.stored(mongo, ofTheOther)).as("the workflow template of the other owner")
			.isEqualTo(otherBefore);
	}

	@Test
	void deletesGiveNoContentWhenTheTenantAdminDeletesTheWorkflowTemplatesOfOtherOwners() {
		LoggedInUser admin = anAdmin();
		String first = makeTemplate(aMember(), "Tickets to CMDB");
		String second = makeTemplate(aMember(), "Tickets to CMDB");
		String third = makeTemplate(aMember(), "Tickets to CMDB");

		assertDeleted(delete(admin, first));
		assertDeleted(deleteList(admin, second, third));

		assertGone(first);
		assertGone(second);
		assertGone(third);
	}

	/// The self-host mode has only 1 tenant, so the test moves a stored workflow template to another one.
	@Test
	void deletesGiveNotFoundAndDeleteNothingWhenAWorkflowTemplateBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String elsewhere = makeTemplate(owner, "Tickets to CMDB");
		String here = makeTemplate(owner, "Tickets Berlin");
		WorkflowTemplateRequests.setField(mongo, elsewhere, "tenantId", "another-tenant");
		Document before = WorkflowTemplateRequests.stored(mongo, elsewhere);

		for (LoggedInUser sender : List.of(owner, admin)) {
			LoginRequests.assertProblem(delete(sender, elsewhere), HttpStatus.NOT_FOUND, NOT_FOUND);
			MvcTestResult ofBoth = deleteList(sender, here, elsewhere);
			LoginRequests.assertProblem(ofBoth, HttpStatus.NOT_FOUND, NOT_FOUND);
			assertThat(keysOf(ofBoth)).containsExactly(elsewhere);
		}
		assertThat(WorkflowTemplateRequests.stored(mongo, elsewhere)).as("the workflow template of the other tenant")
			.isEqualTo(before);
		assertThat(WorkflowTemplateRequests.find(mongo, here)).as("the workflow template of the current tenant")
			.isNotNull();
	}

	@Test
	void deletesNeedNoRoleWhenTheOwnerDeletes() {
		LoggedInUser owner = aMember();
		String first = makeTemplate(owner, "Tickets to CMDB");
		String second = makeTemplate(owner, "Tickets Berlin");
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		assertDeleted(WorkflowTemplateRequests.delete(mvc, withoutARole, first));
		assertDeleted(WorkflowTemplateRequests.deleteList(mvc, withoutARole, second));

		assertGone(first);
		assertGone(second);
	}

	/// The workflow template that got a new owner stays, because only the new owner may delete it.
	@Test
	void deleteListGivesNoContentAndDeletesTheOthersWhenTheAccessTo1GoesAwayDirectlyBeforeTheDelete() {
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String first = makeTemplate(owner, "First");
		String second = makeTemplate(owner, "Second");
		String third = makeTemplate(owner, "Third");
		AtomicBoolean done = OtherWrite.beforeTheDelete(documents, WorkflowTemplateDocument.class,
				() -> WorkflowTemplateRequests.setField(mongo, second, "owner", newOwner.userId()));

		MvcTestResult delete = deleteList(owner, first, second, third);

		assertDeleted(delete);
		assertThat(done).as("the new owner came").isTrue();
		assertGone(first);
		assertGone(third);
		assertThat(WorkflowTemplateRequests.read(mvc, newOwner.sessionJwt(), second)).as("the read of the new owner")
			.hasStatusOk();
	}

	@Test
	void deleteListGivesNoContentAndDeletesTheOthersWhenAnotherRequestDeletes1DirectlyBefore() {
		LoggedInUser owner = aMember();
		String first = makeTemplate(owner, "First");
		String second = makeTemplate(owner, "Second");
		AtomicBoolean done = OtherWrite.beforeTheDelete(documents, WorkflowTemplateDocument.class,
				() -> assertDeleted(delete(owner, first)));

		MvcTestResult delete = deleteList(owner, first, second);

		assertDeleted(delete);
		assertThat(done).as("the other delete came").isTrue();
		assertGone(first);
		assertGone(second);
	}

	/// The same request passes after the unlock, so only the lock refuses it.
	@ParameterizedTest(name = "{0} by {1}")
	@MethodSource("deletesAndSenders")
	void deleteGivesAccessDeniedAndDeletesNothingWhenTheSenderIsLocked(Delete kind, Sender by) {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, "Tickets to CMDB");
		LoggedInUser sender = by == Sender.OWNER ? owner : anAdmin();
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, LOCK);

		MvcTestResult whileLocked = send(kind, sender, key);

		LoginRequests.assertProblem(whileLocked, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(WorkflowTemplateRequests.find(mongo, key)).as("the stored workflow template").isNotNull();
		UserRequests.changeAsTheDefaultAdmin(mvc, sender, UNLOCK);
		assertDeleted(send(kind, sender, key));
		assertGone(key);
	}

	static Stream<Arguments> deletesAndSenders() {
		return Stream.of(Delete.values())
			.flatMap(kind -> Stream.of(Sender.values()).map(sender -> arguments(kind, sender)));
	}

	@ParameterizedTest
	@EnumSource
	void deleteListGivesAccessDeniedAndDeletesNothingWhenTheSenderIsLockedWhileTheBodyArrives(Sender by) {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, "Tickets to CMDB");
		LoggedInUser sender = by == Sender.OWNER ? owner : anAdmin();
		body.set(() -> UserRequests.changeAsTheDefaultAdmin(mvc, sender, LOCK));

		MvcTestResult delete = deleteList(sender, key);

		assertThat(body.isWaiting()).as("the lock still waits for the body").isFalse();
		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(WorkflowTemplateRequests.find(mongo, key)).as("the stored workflow template").isNotNull();
	}

	/// A delete of the owner moves its workflow template, so the deleted sender is a tenant admin.
	@ParameterizedTest
	@EnumSource
	void deleteGivesStatus401WithoutABodyAndDeletesNothingWhenTheSenderWasDeleted(Delete kind) {
		LoggedInUser owner = aMember();
		String key = makeTemplate(owner, "Tickets to CMDB");
		LoggedInUser sender = anAdmin();
		UserRequests.deleteAsTheDefaultAdmin(mvc, sender);

		MvcTestResult delete = send(kind, sender, key);

		LoginRequests.assertUnauthorized(delete);
		assertThat(WorkflowTemplateRequests.find(mongo, key)).as("the stored workflow template").isNotNull();
		assertDeleted(send(kind, owner, key));
	}

	@ParameterizedTest
	@EnumSource
	void deleteGivesAccessDeniedAndDeletesNothingWhenOnlyTheSessionJwtMakesTheSenderATenantAdmin(Delete kind) {
		String key = makeTemplate(aMember(), "Tickets to CMDB");
		LoggedInUser formerAdmin = anAdmin();
		UserRequests.changeAsTheDefaultAdmin(mvc, formerAdmin, NO_ADMIN_ROLE);

		MvcTestResult delete = send(kind, formerAdmin, key);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(WorkflowTemplateRequests.find(mongo, key)).as("the stored workflow template").isNotNull();
	}

	@Test
	void deletesUseTheStoredRolesOnlyForOtherOwnersWhenTheSenderLostTheAdminRole() {
		LoggedInUser formerAdmin = anAdmin();
		String first = makeTemplate(formerAdmin, "First");
		String second = makeTemplate(formerAdmin, "Second");
		String ofTheOther = makeTemplate(aMember(), "Tickets to CMDB");
		UserRequests.changeAsTheDefaultAdmin(mvc, formerAdmin, NO_ADMIN_ROLE);

		MvcTestResult withTheOther = deleteList(formerAdmin, first, ofTheOther);

		LoginRequests.assertProblem(withTheOther, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(WorkflowTemplateRequests.find(mongo, first)).as("the own workflow template").isNotNull();
		assertThat(WorkflowTemplateRequests.find(mongo, ofTheOther)).as("the one of the other owner").isNotNull();
		assertDeleted(delete(formerAdmin, first));
		assertDeleted(deleteList(formerAdmin, second));
	}

	@ParameterizedTest(name = "{0}, for everyone: {1}, {2}")
	@CsvSource({ "ONE, false, delete", "ONE, true, delete", "ONE, false, admin", "LIST, false, delete",
			"LIST, true, delete", "LIST, false, admin" })
	void deleteGivesNoContentWhenTheEntryIsDeleteOrAdmin(Delete kind, boolean everyone, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = makeTemplate(owner, "Tickets to CMDB");
		if (everyone) {
			WorkflowTemplateRequests.shareWithEveryone(mvc, owner, level, key);
		}
		else {
			share(owner, sender, level, key);
		}

		MvcTestResult delete = send(kind, sender, key);

		assertDeleted(delete);
		assertGone(key);
	}

	@ParameterizedTest(name = "{0}, {1}")
	@CsvSource({ "ONE, view", "ONE, edit", "LIST, view", "LIST, edit" })
	void deleteGivesAccessDeniedAndDeletesNothingWhenTheEntryIsBelowDelete(Delete kind, String level) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = makeTemplate(owner, "Tickets to CMDB");
		share(owner, sender, level, key);
		Document before = WorkflowTemplateRequests.stored(mongo, key);

		MvcTestResult delete = send(kind, sender, key);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template").isEqualTo(before);
	}

	@Test
	void deleteListGivesAccessDeniedThatNamesEachKeyBelowDeleteAndDeletesNothingWhenTheListHasThem() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String own = makeTemplate(sender, "Own");
		String withDelete = makeTemplate(owner, "With delete");
		String withEdit = makeTemplate(owner, "With edit");
		String withView = makeTemplate(owner, "With view");
		share(owner, sender, "delete", withDelete);
		share(owner, sender, "edit", withEdit);
		share(owner, sender, "view", withView);

		MvcTestResult delete = deleteList(sender, own, withDelete, withEdit, withView);

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(keysOf(delete)).containsExactlyInAnyOrder(withEdit, withView);
		assertKept(own, withDelete, withEdit, withView);
	}

	/// The key with `view` is the first one, so an examination that stops at the first refusal gives 403.
	@Test
	void deleteListGivesNotFoundThatNamesOnlyTheKeysWithoutAccessWhenTheListAlsoHasAKeyBelowDelete() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String withView = makeTemplate(owner, "With view");
		String withoutAccess = makeTemplate(owner, "Without access");
		String own = makeTemplate(sender, "Own");
		share(owner, sender, "view", withView);

		MvcTestResult delete = deleteList(sender, withView, withoutAccess, UNKNOWN_KEY, own);

		LoginRequests.assertProblem(delete, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(keysOf(delete)).containsExactlyInAnyOrder(withoutAccess, UNKNOWN_KEY);
		assertKept(withView, withoutAccess, own);
	}

	@Test
	void deleteListGivesNoContentAndDeletesTheOthersWhenTheEntryOf1IsLoweredDirectlyBeforeTheDelete() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String first = makeTemplate(owner, "First");
		String second = makeTemplate(owner, "Second");
		String third = makeTemplate(sender, "Third");
		share(owner, sender, "delete", first);
		share(owner, sender, "delete", second);
		AtomicBoolean done = OtherWrite.beforeTheDelete(documents, WorkflowTemplateDocument.class,
				() -> share(owner, sender, "edit", second));

		MvcTestResult delete = deleteList(sender, first, second, third);

		assertDeleted(delete);
		assertThat(done).as("the lower access level came").isTrue();
		assertGone(first);
		assertGone(third);
		assertKept(second);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "edit, FORBIDDEN, access-denied", "none, NOT_FOUND, workflow-template-not-found" })
	void deleteOf1IsRefusedAndDeletesNothingWhenTheEntryIsLoweredDirectlyBeforeTheDelete(String level,
			HttpStatus status, String code) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String key = makeTemplate(owner, "Tickets to CMDB");
		share(owner, sender, "delete", key);
		AtomicBoolean done = OtherWrite.beforeTheDelete(documents, WorkflowTemplateDocument.class,
				() -> share(owner, sender, level, key));

		MvcTestResult delete = delete(sender, key);

		assertThat(done).as("the lower access level came").isTrue();
		assertKept(key);
		LoginRequests.assertProblem(delete, status, code);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String makeWorkflow(LoggedInUser owner) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withASequence().toString()));
	}

	private String makeFrom(LoggedInUser owner, String workflow, String name) {
		return WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.body(name, workflow).toString()));
	}

	private String makeTemplate(LoggedInUser owner, String name) {
		return WorkflowTemplateRequests.makeWithName(mvc, owner, name);
	}

	private MvcTestResult delete(LoggedInUser sender, String key) {
		return WorkflowTemplateRequests.delete(mvc, sender.sessionJwt(), key);
	}

	private MvcTestResult deleteList(LoggedInUser sender, String... keys) {
		return WorkflowTemplateRequests.deleteList(mvc, sender.sessionJwt(), keys);
	}

	private MvcTestResult send(Delete kind, LoggedInUser sender, String key) {
		return kind == Delete.ONE ? delete(sender, key) : deleteList(sender, key);
	}

	private void share(LoggedInUser owner, LoggedInUser user, String level, String key) {
		WorkflowTemplateRequests.shareWith(mvc, mongo, owner, user, level, key);
	}

	private void assertKept(String... keys) {
		assertThat(keys).as("the kept workflow templates")
			.allSatisfy(key -> assertThat(WorkflowTemplateRequests.find(mongo, key)).isNotNull());
	}

	private void assertGone(String key) {
		assertThat(WorkflowTemplateRequests.find(mongo, key)).as("the deleted workflow template").isNull();
	}

	private static void assertDeleted(MvcTestResult delete) {
		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT).bodyText().isEmpty();
	}

	private static List<String> keysOf(MvcTestResult refused) {
		return JsonPath.read(LoginRequests.bodyOf(refused), "$.keys");
	}

	enum Delete {

		ONE, LIST

	}

	enum Sender {

		OWNER, TENANT_ADMIN

	}

}
