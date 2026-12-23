package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.mongodb.client.result.DeleteResult;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The owner or the tenant admin deletes 1 workflow with {@code DELETE /api/workflows/{key}}. The response has the
 * status code 204 and no body. After the delete, a read gives the status code 404, the database keeps no document of
 * the workflow, and its owner can use the workflow name again. The other workflows stay as they are. A delete examines
 * no header {@code If-Match}. A session JWT is sufficient, also without a role.
 * <p>
 * Each other OpenCelium user gets the status code 404 and {@code workflow-not-found}, the same response as for a
 * workflow key that no workflow has. A workflow of another tenant also gets 404, also for its owner and for the tenant
 * admin. A tenant admin that was deleted after its login gets the status code 401, because a delete needs the access
 * level admin, and the rule for it reads the stored sender. Core deletes nothing in these cases. The default admin of
 * the setup is a tenant admin; the other OpenCelium users of the tests have the role {@code MEMBER}, if a test does not
 * give another role.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowDeleteIntegrationTest {

	private static final String NOT_FOUND = "workflow-not-found";

	/** A key in the form of a workflow key that no workflow has. */
	private static final String UNKNOWN_KEY = "AAAAAAAAAAAAAAAAAAAAAA";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowDeleteIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	TokenSignature signature;

	@Test
	void deleteGivesNoContentAndOnlyThatWorkflowIsGoneWhenTheOwnerDeletesOneOfTwoWorkflows() {
		LoggedInUser owner = aMember();
		String deleted = make(owner, "Sync tickets");
		String kept = make(owner, "Close tickets");
		Document keptBefore = StoredWorkflows.workflow(mongo, kept);

		MvcTestResult delete = WorkflowRequests.delete(mvc, owner.sessionJwt(), deleted);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delete).bodyText().as("the body of the delete").isEmpty();
		assertGone(owner, deleted);
		assertThat(StoredWorkflows.workflow(mongo, kept)).as("the other workflow").isEqualTo(keptBefore);
	}

	@Test
	void deleteGivesNoContentAndTheWorkflowIsGoneWhenTheTenantAdminDeletesAWorkflowOfAnotherOwner() {
		LoggedInUser owner = aMember();
		String key = make(owner, "Sync tickets");

		MvcTestResult delete = WorkflowRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);

		assertThat(delete).as("the delete of the tenant admin").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	/** A new workflow has the revision number 1, so the header names another one. */
	@Test
	void deleteGivesNoContentAndTheWorkflowIsGoneWhenIfMatchHasAnotherRevisionNumber() {
		LoggedInUser owner = aMember();
		String key = make(owner, "Sync tickets");

		MvcTestResult delete = mvc.delete()
			.uri(WorkflowRequests.PATH + "/{key}", key)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.sessionJwt())
			.header(HttpHeaders.IF_MATCH, "\"7\"")
			.exchange();

		assertThat(delete).as("the delete with If-Match").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	@Test
	void deleteMakesTheNameAvailableWhenTheOwnerMakesAWorkflowWithTheNameAfterIt() {
		LoggedInUser owner = aMember();
		String deleted = make(owner, "Sync tickets");

		MvcTestResult delete = WorkflowRequests.delete(mvc, owner.sessionJwt(), deleted);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(make(owner, "Sync tickets")).as("the key of the new workflow").isNotEqualTo(deleted);
	}

	/**
	 * The test compares the delete of the workflow of another owner with a delete of the same key after the workflow is
	 * gone, so that the 2 responses can be equal in each byte.
	 */
	@Test
	void deleteGivesTheResponseOfAnUnknownKeyAndDeletesNothingWhenTheWorkflowBelongsToAnotherOwner() {
		String key = make(aMember(), "Sync tickets");
		LoggedInUser other = aMember();
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult deleteOfAnother = WorkflowRequests.delete(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(deleteOfAnother, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused delete").isEqualTo(before);
		long removed = mongo.getCollection(StoredWorkflows.COLLECTION).deleteOne(new Document("_id", key))
			.getDeletedCount();
		assertThat(removed).as("the removed workflows").isEqualTo(1L);
		MvcTestResult deleteOfUnknown = WorkflowRequests.delete(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(deleteOfUnknown, HttpStatus.NOT_FOUND, NOT_FOUND);
		assertThat(LoginRequests.bodyOf(deleteOfAnother)).as("the body")
			.isEqualTo(LoginRequests.bodyOf(deleteOfUnknown));
	}

	@Test
	void deleteGivesWorkflowNotFoundWhenNoWorkflowHasTheKey() {
		MvcTestResult ofAMember = WorkflowRequests.delete(mvc, aMember().sessionJwt(), UNKNOWN_KEY);
		MvcTestResult ofTheAdmin = WorkflowRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				UNKNOWN_KEY);

		LoginRequests.assertProblem(ofAMember, HttpStatus.NOT_FOUND, NOT_FOUND);
		LoginRequests.assertProblem(ofTheAdmin, HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	/** The test moves the stored workflow to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void deleteGivesWorkflowNotFoundToTheOwnerAndTheTenantAdminAndDeletesNothingWhenTheWorkflowIsInAnotherTenant() {
		LoggedInUser owner = aMember();
		String key = make(owner, "Sync tickets");
		StoredWorkflows.setField(mongo, key, "tenantId", "another-tenant");
		Document before = StoredWorkflows.workflow(mongo, key);

		for (String sessionJwt : List.of(owner.sessionJwt(), LoginRequests.sessionJwtOfTheDefaultAdmin(mvc))) {
			LoginRequests.assertProblem(WorkflowRequests.delete(mvc, sessionJwt, key), HttpStatus.NOT_FOUND, NOT_FOUND);
		}

		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow of the other tenant").isEqualTo(before);
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void deleteNeedsASessionJwtAndNoRoleWhenTheOwnerDeletes() {
		LoggedInUser owner = aMember();
		String key = make(owner, "Sync tickets");
		Document before = StoredWorkflows.workflow(mongo, key);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		MvcTestResult withoutASession = mvc.delete().uri(WorkflowRequests.PATH + "/{key}", key).exchange();

		assertThat(withoutASession).as("the delete without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused delete").isEqualTo(before);
		assertThat(WorkflowRequests.delete(mvc, withoutARole, key)).as("the delete without a role")
			.hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
	}

	/** The session JWT of the deleted tenant admin has the role {@code ADMIN} until it expires. */
	@Test
	void deleteGivesStatus401WithoutABodyAndDeletesNothingWhenTheTenantAdminWasDeletedAfterItsLogin() {
		String key = make(aMember(), "Sync tickets");
		Document before = StoredWorkflows.workflow(mongo, key);
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(admin.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult delete = WorkflowRequests.delete(mvc, admin.sessionJwt(), key);

		assertThat(delete).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(delete).bodyText().isEmpty();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the workflow after the refused delete").isEqualTo(before);
	}

	/**
	 * A text in place of the list {@code order} damages the draft, and an error of the database access could then show
	 * the nodes. A delete needs no part of the draft, so the owner can still remove the workflow.
	 */
	@Test
	void deleteGivesNoContentAndShowsNoValueOfANodeInTheLogWhenTheStoredDraftIsDamaged(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withRequestBody("{ \"text\": \"" + marker + "\" }")));
		StoredWorkflows.setField(mongo, key, "order", "no list");

		MvcTestResult delete = WorkflowRequests.delete(mvc, owner.sessionJwt(), key);

		assertThat(delete).as("the delete").hasStatus(HttpStatus.NO_CONTENT);
		assertGone(owner, key);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** The read of the workflow gives 404, and the database keeps no document of it. */
	private void assertGone(LoggedInUser reader, String key) {
		LoginRequests.assertProblem(WorkflowRequests.read(mvc, reader.sessionJwt(), key), HttpStatus.NOT_FOUND,
				NOT_FOUND);
		assertThat(StoredWorkflows.findWorkflow(mongo, key)).as("the stored workflow %s", key).isNull();
	}

	/** Makes a workflow with the name, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, String name) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("request_1", REQUEST).put("name", name).toString()));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
