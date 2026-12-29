package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.mongodb.MongoWriteException;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The delete of an OpenCelium user with {@code DELETE /api/users/{id}} gives each workflow of that OpenCelium user to
 * the new owner: the OpenCelium user of the query parameter {@code newOwner}, or the sender of the delete without it.
 * The new owner lists and reads each moved workflow with its own username as the owner and with the content that the
 * workflow had. The deleted OpenCelium user has no access any more, also with a session JWT that did not expire.
 * <p>
 * When the new owner has a workflow with the name of a moved workflow already, not case-sensitive, the moved workflow
 * gets the name with {@code _} and a number, cut to 100 characters, and the next revision number. A moved workflow that
 * keeps its name keeps its revision number.
 * <p>
 * The move removes the ACL entry for the new owner from a moved workflow, and each ACL entry for the deleted OpenCelium
 * user from the workflows of the tenant. The other ACL entries stay, and a workflow of another tenant does not change.
 * The tests write the ACL entries of a workflow directly into its document.
 * <p>
 * A tenant admin, an OpenCelium user with the role {@code ADMIN}, sends each delete. Each test has its own OpenCelium
 * users.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowMoveIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String THIRD_ETAG = "\"3\"";

	private static final String SCHEDULES = "schedules";

	private static final int DOCUMENT_VALIDATION_FAILURE = 121;

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowMoveIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** Each test starts without a workflow: an ACL entry for everyone shows in the list of each test. */
	@BeforeEach
	void removeEachWorkflow() {
		mongo.getCollection(StoredWorkflows.COLLECTION).deleteMany(new Document());
	}

	/**
	 * The first workflow has the revision number 2 before the move, so that a reset to 1 does not pass. The connector of
	 * its nodes moves too, so the read of the new owner has no warning, the same as the read before the move.
	 */
	@Test
	void deleteGivesEachWorkflowWithItsFieldsAndItsRevisionNumberToTheNewOwnerWhenAnAdminDeletesTheOwner() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String sync = make(ben, WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, ben)));
		StoredWorkflows.setField(mongo, sync, "revision", 2L);
		String close = make(ben, named("Close tickets"));
		String own = make(carl, named("Own tickets"));
		Document ownBefore = StoredWorkflows.workflow(mongo, own);
		Map<String, Object> syncBefore = readBy(ben, sync, SECOND_ETAG);
		Map<String, Object> closeBefore = readBy(ben, close, FIRST_ETAG);
		assertThat(syncBefore).as("the read before the move").containsEntry("warnings", List.of());

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		String username = LoginRequests.usernameOf(mongo, carl);
		assertThat(readBy(carl, sync, SECOND_ETAG)).as("the read of the first moved workflow")
			.isEqualTo(with(syncBefore, "owner", username));
		assertThat(readBy(carl, close, FIRST_ETAG)).as("the read of the second moved workflow")
			.isEqualTo(with(closeBefore, "owner", username));
		assertThat(ownersInTheListOf(carl)).as("the owner of each workflow in the list of the new owner")
			.isEqualTo(Map.of(sync, username, close, username, own, username));
		assertThat(StoredWorkflows.workflow(mongo, own)).as("the workflow that the new owner had before")
			.isEqualTo(ownBefore);
	}

	@Test
	void deleteKeepsTheSettingsOfTheWorkflowWhenTheWorkflowMovesToTheNewOwner() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String key = make(ben, WorkflowFixture.withEachSetting());

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(readBy(carl, key, FIRST_ETAG)).as("the read of the new owner")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, carl))
			.containsEntry("settings",
					Map.of("timeZone", "Europe/Berlin", "maxDurationSeconds", 600, "secondStart", "parallel", "fullLog",
							Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5)));
	}

	/** The list without {@code all=true} gives a tenant admin only its own workflows and the shared ones. */
	@Test
	void deleteGivesTheWorkflowToTheSenderWhenAnAdminDeletesTheOwnerWithoutANewOwner() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		String key = make(ben, named("Sync tickets"));

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		String username = LoginRequests.usernameOf(mongo, admin);
		assertThat(readBy(admin, key, FIRST_ETAG)).as("the read of the sender").containsEntry("owner", username);
		assertThat(ownersInTheListOf(admin)).as("the owner of each workflow in the list of the sender")
			.isEqualTo(Map.of(key, username));
	}

	/** Core accepts the session JWT of a deleted OpenCelium user until it expires. */
	@Test
	void readGivesWorkflowNotFoundToTheDeletedOwnerWhenItsWorkflowMovedToTheNewOwner() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		String key = make(ben, named("Sync tickets"));
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), aMember().userId()));

		MvcTestResult read = WorkflowRequests.read(mvc, ben.sessionJwt(), key);

		LoginRequests.assertProblem(read, HttpStatus.NOT_FOUND, "workflow-not-found");
	}

	/**
	 * The moved workflow has the revision number 2 before the move. The make of the new owner after the move shows that
	 * the new name is in use, not case-sensitive.
	 */
	@Test
	void deleteGivesTheMovedWorkflowTheNameWithTwoAndTheNextRevisionNumberWhenTheNewOwnerHasItsNameInAnotherCase() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String own = make(carl, named("sync tickets"));
		Document ownBefore = StoredWorkflows.workflow(mongo, own);
		String moved = make(ben, named("Sync Tickets"));
		StoredWorkflows.setField(mongo, moved, "revision", 2L);
		Map<String, Object> before = readBy(ben, moved, SECOND_ETAG);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(readBy(carl, moved, THIRD_ETAG)).as("the read of the moved workflow")
			.isEqualTo(with(with(before, "name", "Sync Tickets_2"), "owner", LoginRequests.usernameOf(mongo, carl)));
		assertThat(StoredWorkflows.workflow(mongo, own)).as("the workflow that the new owner had before")
			.isEqualTo(ownBefore);
		MvcTestResult make = WorkflowRequests.make(mvc, carl.sessionJwt(), named("SYNC TICKETS_2").toString());
		LoginRequests.assertProblem(make, HttpStatus.CONFLICT, "workflow-name-in-use");
	}

	/** A workflow name has 100 characters or less, also with the number. */
	@Test
	void deleteCutsTheNameTo100CharactersWithTheNumberWhenTheNewOwnerHasTheLongestName() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String longest = "x".repeat(100);
		make(carl, named(longest));
		String moved = make(ben, named(longest));

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(readBy(carl, moved, SECOND_ETAG)).as("the read of the moved workflow")
			.containsEntry("name", "x".repeat(98) + "_2");
	}

	/** The removal of the entry changes no content, so the moved workflow keeps its revision number. */
	@Test
	void deleteRemovesTheEntryOfTheNewOwnerAndKeepsTheOtherEntriesOfTheMovedWorkflowWhenTheNewOwnerHasAnEntry() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		LoggedInUser dora = aMember();
		String key = make(ben, named("Sync tickets"));
		StoredWorkflows.setField(mongo, key, "acl",
				List.of(userEntry(dora, "execute"), userEntry(carl, "edit"), everyoneEntry("view")));
		Document before = StoredWorkflows.workflow(mongo, key);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(StoredWorkflows.workflow(mongo, key)).as("the moved workflow")
			.isEqualTo(new Document(before).append("owner", carl.userId())
				.append("acl", List.of(userEntry(dora, "execute"), everyoneEntry("view"))));
	}

	/** Each workflow keeps its owner and each other field, also its revision number. */
	@Test
	void deleteRemovesOnlyTheEntriesOfTheUserWhenWorkflowsOfOtherOwnersHaveEntriesForTheUser() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		LoggedInUser dora = aMember();
		String ofCarl = make(carl, named("Sync tickets"));
		String ofDora = make(dora, named("Sync tickets"));
		StoredWorkflows.setField(mongo, ofCarl, "acl",
				List.of(userEntry(dora, "execute"), userEntry(ben, "edit"), everyoneEntry("view")));
		StoredWorkflows.setField(mongo, ofDora, "acl", List.of(userEntry(ben, "admin")));
		Document ofCarlBefore = StoredWorkflows.workflow(mongo, ofCarl);
		Document ofDoraBefore = StoredWorkflows.workflow(mongo, ofDora);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));

		assertThat(StoredWorkflows.workflow(mongo, ofCarl)).as("the workflow with 3 ACL entries")
			.isEqualTo(new Document(ofCarlBefore).append("acl",
					List.of(userEntry(dora, "execute"), everyoneEntry("view"))));
		assertThat(StoredWorkflows.workflow(mongo, ofDora)).as("the workflow with only the ACL entry of the deleted user")
			.isEqualTo(new Document(ofDoraBefore).append("acl", List.of()));
	}

	/** The test moves 2 stored workflows to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void deleteChangesNoWorkflowOfAnotherTenantWhenItMovesTheWorkflowOfTheCurrentTenant() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String moved = make(ben, named("Sync tickets"));
		String ownedElsewhere = make(ben, named("Close tickets"));
		String sharedElsewhere = make(carl, named("Own tickets"));
		StoredWorkflows.setField(mongo, sharedElsewhere, "acl", List.of(userEntry(ben, "edit")));
		StoredWorkflows.setField(mongo, ownedElsewhere, "tenantId", "another-tenant");
		StoredWorkflows.setField(mongo, sharedElsewhere, "tenantId", "another-tenant");
		Document ownedBefore = StoredWorkflows.workflow(mongo, ownedElsewhere);
		Document sharedBefore = StoredWorkflows.workflow(mongo, sharedElsewhere);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertThat(readBy(carl, moved, FIRST_ETAG)).as("the read of the workflow of the current tenant")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, carl));
		assertThat(StoredWorkflows.workflow(mongo, ownedElsewhere)).as("the workflow of the user in the other tenant")
			.isEqualTo(ownedBefore);
		assertThat(StoredWorkflows.workflow(mongo, sharedElsewhere))
			.as("the workflow with an ACL entry in the other tenant")
			.isEqualTo(sharedBefore);
	}

	/** The schedule must never be on for the new owner, so the workflow stays until its schedule is off. */
	@Test
	void deleteKeepsTheWorkflowWithItsOwnerWhenTheDatabaseRefusesTheSwitchOffOfItsSchedule() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String workflow = make(ben, named("Sync tickets"));
		String schedule = makeSchedule(ben, workflow);
		Document before = StoredWorkflows.workflow(mongo, workflow);

		MvcTestResult stopped = withRuleOfTheCollection(SCHEDULES, new Document("enabled", true),
				() -> UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertRefusedByTheRule(stopped);
		assertThat(StoredWorkflows.workflow(mongo, workflow)).as("the workflow after the stopped delete")
			.isEqualTo(before);
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));
		assertThat(readBy(carl, workflow, FIRST_ETAG)).as("the read of the new owner after the second delete")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, carl));
		assertSwitchedOff(carl, schedule);
	}

	@Test
	void deleteLeavesTheScheduleOffWhenTheDatabaseRefusesTheNewOwnerOfItsWorkflow() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser carl = aMember();
		String workflow = make(ben, named("Sync tickets"));
		String schedule = makeSchedule(ben, workflow);
		Document before = StoredWorkflows.workflow(mongo, workflow);

		MvcTestResult stopped = withRuleOfTheCollection(StoredWorkflows.COLLECTION, new Document("owner", ben.userId()),
				() -> UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));

		assertRefusedByTheRule(stopped);
		assertThat(StoredWorkflows.workflow(mongo, workflow)).as("the workflow after the stopped delete")
			.isEqualTo(before);
		assertSwitchedOff(admin, schedule);
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), carl.userId()));
		assertThat(readBy(carl, workflow, FIRST_ETAG)).as("the read of the new owner after the second delete")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, carl));
		assertSwitchedOff(carl, schedule);
	}

	/** MongoDB refuses each write of a document that does not match the rule; an empty rule permits each one. */
	private MvcTestResult withRuleOfTheCollection(String collection, Document rule, Supplier<MvcTestResult> request) {
		setRuleOfTheCollection(collection, rule);
		try {
			return request.get();
		}
		finally {
			setRuleOfTheCollection(collection, new Document());
		}
	}

	/** Only 1 collection has a rule during the request, so the error number also shows which write MongoDB refused. */
	private static void assertRefusedByTheRule(MvcTestResult stopped) {
		assertThat(stopped).as("the stopped delete").failure().rootCause()
			.isExactlyInstanceOf(MongoWriteException.class)
			.isInstanceOfSatisfying(MongoWriteException.class, refusal -> assertThat(refusal.getCode())
				.as("the error number").isEqualTo(DOCUMENT_VALIDATION_FAILURE));
	}

	private void setRuleOfTheCollection(String collection, Document rule) {
		mongo.getDb().runCommand(new Document("collMod", collection).append("validator", rule));
	}

	private void assertSwitchedOff(LoggedInUser reader, String schedule) {
		assertThat(ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), schedule)))
			.as("the schedule").containsEntry("enabled", false).containsEntry("nextRunAt", null);
	}

	private String makeSchedule(LoggedInUser owner, String workflow) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each night", "0 30 2 * * *", true)));
	}

	private static void assertDeleted(MvcTestResult delete) {
		assertThat(delete).as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
	}

	/** The read form of the workflow for the OpenCelium user; the read must succeed with the header ETag. */
	private Map<String, Object> readBy(LoggedInUser reader, String key, String etag) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the workflow").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(etag);
		return WorkflowRequests.fieldsOf(read);
	}

	/** The username of the owner of each workflow in the list of the OpenCelium user, by the workflow key. */
	private Map<String, String> ownersInTheListOf(LoggedInUser reader) {
		Map<String, String> owners = new LinkedHashMap<>();
		WorkflowRequests.entriesOf(WorkflowRequests.list(mvc, reader.sessionJwt()))
			.forEach(entry -> owners.put((String) entry.get("key"), (String) entry.get("owner")));
		return owners;
	}

	/** @return the read form with another value of 1 field */
	private static Map<String, Object> with(Map<String, Object> read, String field, String value) {
		Map<String, Object> changed = new LinkedHashMap<>(read);
		changed.put(field, value);
		return changed;
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** A correct workflow with the name. */
	private static ObjectNode named(String name) {
		return WorkflowFixture.withNode("request_1", REQUEST).put("name", name);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN}, a tenant admin, and logs it in. */
	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

}
