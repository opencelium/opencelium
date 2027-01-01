package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.everyoneEntry;
import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowTemplateMoveIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String THIRD_ETAG = "\"3\"";

	private static final String NAME = "Tickets to CMDB";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateMoveIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/// A workflow template with an ACL entry for everyone is also in the list of a user of another test.
	@BeforeEach
	void removeEachWorkflowTemplate() {
		mongo.getCollection(WorkflowTemplateRequests.COLLECTION).deleteMany(new Document());
	}

	/// The first one has the revision number 2 before the move, so that a reset to 1 does not pass.
	@Test
	void deleteGivesEachWorkflowTemplateAsItIsToTheNewOwnerWhenAnAdminDeletesTheOwner() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String first = makeWithAPlace(owner);
		WorkflowTemplateRequests.setField(mongo, first, "revision", 2L);
		String second = WorkflowTemplateRequests.makeWithName(mvc, owner, "Tickets Berlin");
		String own = WorkflowTemplateRequests.makeWithName(mvc, newOwner, "Tickets Hamburg");
		Map<String, Object> firstBefore = readBy(owner, first, SECOND_ETAG);
		Map<String, Object> secondBefore = readBy(owner, second, FIRST_ETAG);
		Document ownBefore = WorkflowTemplateRequests.stored(mongo, own);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), owner.userId(), newOwner.userId()));

		String username = LoginRequests.usernameOf(mongo, newOwner);
		assertThat(readBy(newOwner, first, SECOND_ETAG)).as("the read of the first one")
			.isEqualTo(with(firstBefore, "owner", username));
		assertThat(readBy(newOwner, second, FIRST_ETAG)).as("the read of the second one")
			.isEqualTo(with(secondBefore, "owner", username));
		assertThat(WorkflowTemplateRequests.stored(mongo, own)).as("the one that the new owner had before")
			.isEqualTo(ownBefore);
	}

	@Test
	void newOwnerListsChangesAndDeletesTheWorkflowTemplateWhenAnAdminDeletedTheOwner() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String key = makeWithAPlace(owner);
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), owner.userId(), newOwner.userId()));

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, newOwner.sessionJwt());
		MvcTestResult change = WorkflowTemplateRequests.change(mvc, newOwner.sessionJwt(), key, FIRST_ETAG,
				"{\"name\": \"Tickets Berlin\"}");
		MvcTestResult delete = WorkflowTemplateRequests.delete(mvc, newOwner.sessionJwt(), key);

		assertThat(WorkflowRequests.entriesOf(list)).as("the list of the new owner")
			.extracting(entry -> entry.get("key"))
			.containsExactly(key);
		assertThat(change).as("the change of the new owner").hasStatusOk();
		assertThat(delete).as("the delete of the new owner").hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void deleteGivesTheWorkflowTemplateToTheSenderWhenAnAdminDeletesTheOwnerWithoutANewOwner() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		String key = makeWithAPlace(owner);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), owner.userId()));

		assertThat(WorkflowTemplateRequests.stored(mongo, key)).as("the stored workflow template")
			.containsEntry("owner", admin.userId());
	}

	@Test
	void deleteAddsANumberToTheNameAndTheNextRevisionNumberWhenTheNewOwnerHasTheNameInOtherCase() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String own = WorkflowTemplateRequests.makeWithName(mvc, newOwner, "tickets to cmdb");
		Document ownBefore = WorkflowTemplateRequests.stored(mongo, own);
		String moved = makeWithAPlace(owner);
		WorkflowTemplateRequests.setField(mongo, moved, "revision", 2L);
		Map<String, Object> before = readBy(owner, moved, SECOND_ETAG);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), owner.userId(), newOwner.userId()));

		assertThat(readBy(newOwner, moved, THIRD_ETAG)).as("the read of the moved one")
			.isEqualTo(with(with(before, "name", NAME + "_2"), "owner", LoginRequests.usernameOf(mongo, newOwner)));
		assertThat(WorkflowTemplateRequests.stored(mongo, own)).as("the one that the new owner had before")
			.isEqualTo(ownBefore);
		LoginRequests.assertProblem(
				WorkflowTemplateRequests.upload(mvc, newOwner.sessionJwt(),
						WorkflowTemplateRequests.file("TICKETS TO CMDB_2", Map.of(), WorkflowFixture.withASequence())
							.toString()),
				HttpStatus.CONFLICT, "workflow-template-name-in-use");
	}

	@Test
	void deleteCutsTheNameTo100CharactersWithTheNumberWhenTheNewOwnerHasTheLongestName() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String longest = "x".repeat(100);
		WorkflowTemplateRequests.makeWithName(mvc, newOwner, longest);
		String moved = WorkflowTemplateRequests.makeWithName(mvc, owner, longest);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), owner.userId(), newOwner.userId()));

		assertThat(readBy(newOwner, moved, SECOND_ETAG)).containsEntry("name", "x".repeat(98) + "_2");
	}

	@Test
	void deleteRemovesOnlyTheEntriesOfTheNewOwnerAndOfTheDeletedUserWhenTheDocumentsHaveMoreEntries() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		LoggedInUser other = aMember();
		String moved = WorkflowTemplateRequests.makeWithName(mvc, owner, NAME);
		String ofTheOther = WorkflowTemplateRequests.makeWithName(mvc, other, NAME);
		WorkflowTemplateRequests.shareWith(mvc, mongo, owner, other, "delete", moved);
		WorkflowTemplateRequests.shareWith(mvc, mongo, owner, newOwner, "edit", moved);
		WorkflowTemplateRequests.shareWithEveryone(mvc, owner, "view", moved);
		WorkflowTemplateRequests.shareWith(mvc, mongo, other, owner, "edit", ofTheOther);
		WorkflowTemplateRequests.shareWith(mvc, mongo, other, newOwner, "view", ofTheOther);
		Document movedBefore = WorkflowTemplateRequests.stored(mongo, moved);
		Document otherBefore = WorkflowTemplateRequests.stored(mongo, ofTheOther);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), owner.userId(), newOwner.userId()));

		assertThat(WorkflowTemplateRequests.stored(mongo, moved)).as("the moved one")
			.isEqualTo(new Document(movedBefore).append("owner", newOwner.userId())
				.append("acl", List.of(userEntry(other, "delete"), everyoneEntry("view"))));
		assertThat(WorkflowTemplateRequests.stored(mongo, ofTheOther)).as("the one of the other owner")
			.isEqualTo(new Document(otherBefore).append("acl", List.of(userEntry(newOwner, "view"))));
	}

	@Test
	void newOwnerGetsAdminAndTheOtherUserKeepsItsLevelWhenAnAdminDeletesTheOwnerOfASharedWorkflowTemplate() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		LoggedInUser other = aMember();
		String key = WorkflowTemplateRequests.makeWithName(mvc, owner, NAME);
		WorkflowTemplateRequests.shareWith(mvc, mongo, owner, other, "view", key);
		WorkflowTemplateRequests.shareWith(mvc, mongo, owner, newOwner, "edit", key);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), owner.userId(), newOwner.userId()));

		String username = LoginRequests.usernameOf(mongo, newOwner);
		assertThat(readBy(newOwner, key, FIRST_ETAG)).containsEntry("owner", username).containsEntry("access", "admin");
		assertThat(readBy(other, key, FIRST_ETAG)).containsEntry("owner", username).containsEntry("access", "view");
		MvcTestResult access = WorkflowTemplateRequests.readAccess(mvc, newOwner.sessionJwt(), key);
		assertThat(access).as("the read of the access").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(access)).isEqualTo(Map.of("owner", username, "entries",
				List.of(Map.of("user", LoginRequests.usernameOf(mongo, other), "level", "view"))));
	}

	/// The self-host mode has only 1 tenant, so the test moves a stored workflow template to another one.
	@Test
	void deleteChangesNoWorkflowTemplateOfAnotherTenantWhenItMovesTheOneOfTheCurrentTenant() {
		LoggedInUser admin = anAdmin();
		LoggedInUser owner = aMember();
		LoggedInUser newOwner = aMember();
		String here = WorkflowTemplateRequests.makeWithName(mvc, owner, NAME);
		String elsewhere = WorkflowTemplateRequests.makeWithName(mvc, owner, "Tickets Berlin");
		WorkflowTemplateRequests.setField(mongo, elsewhere, "tenantId", "another-tenant");
		Document before = WorkflowTemplateRequests.stored(mongo, elsewhere);

		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), owner.userId(), newOwner.userId()));

		assertThat(WorkflowTemplateRequests.stored(mongo, here)).as("the one of the current tenant")
			.containsEntry("owner", newOwner.userId());
		assertThat(WorkflowTemplateRequests.stored(mongo, elsewhere)).as("the one of the other tenant")
			.isEqualTo(before);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String makeWithAPlace(LoggedInUser owner) {
		ObjectNode workflow = WorkflowFixture.withEachNodeType(ConnectorRequests.makeWithANewInvoker(mvc, owner));
		String workflowKey = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
		return WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.body(NAME, workflowKey).toString()));
	}

	private Map<String, Object> readBy(LoggedInUser user, String key, String etag) {
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, user.sessionJwt(), key);
		assertThat(read).as("the read of the workflow template").hasStatusOk();
		assertThat(read.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly(etag);
		return WorkflowRequests.fieldsOf(read);
	}

	private static Map<String, Object> with(Map<String, Object> fields, String field, Object value) {
		Map<String, Object> changed = new LinkedHashMap<>(fields);
		changed.put(field, value);
		return changed;
	}

	private static void assertDeleted(MvcTestResult delete) {
		assertThat(delete).as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
	}

}
