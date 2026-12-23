package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.mongodb.client.result.DeleteResult;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * An OpenCelium user lists its workflows with {@code GET /api/workflows}. The response has the status code 200 and a
 * JSON array without pages. An entry has exactly the workflow key in {@code key}, the workflow name in {@code name},
 * the description or {@code null} in {@code description}, the username of the owner in {@code owner}, and the access
 * level of the sender in {@code access}: {@code admin} for the owner and for the tenant admin. It holds no part of the
 * draft. The entries are in the order of the workflow names, not case-sensitive, and then in the order of the usernames
 * of the owners. The entry of a workflow whose owner does not exist any more has {@code null} in {@code owner} and
 * comes last among the entries with the same workflow name. A session JWT is sufficient, also without a role, and also
 * after the delete of its OpenCelium user until it expires.
 * <p>
 * No workflow of the tests has an ACL entry. Thus, without the query {@code all=true}, each OpenCelium user gets only
 * its own workflows, also the tenant admin. With it, the tenant admin gets each workflow of the tenant, and another
 * OpenCelium user gets the status code 403. No list holds a workflow of another tenant. The default admin of the setup
 * is the tenant admin; the other OpenCelium users of the tests have the role {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowListIntegrationTest {

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowListIntegrationTest.class, () -> dataDir);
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

	/**
	 * Each test starts without a workflow: the list with {@code all=true} gives each workflow of the tenant, and the
	 * default admin is the same OpenCelium user in each test.
	 */
	@BeforeEach
	void removeEachWorkflow() {
		mongo.getCollection(StoredWorkflows.COLLECTION).deleteMany(new Document());
	}

	/** The workflow name of the other owner differs from 1 of the names of the owner only in the case. */
	@Test
	void listGivesOnlyTheOwnWorkflowsWithExactlyTheFieldsOfAnEntryWhenAnotherOwnerHasAWorkflow() {
		Owner owner = anOwner();
		Owner other = anOwner();
		Map<String, Object> sync = make(owner, "Sync tickets", "Makes a CI for each open ticket.");
		Map<String, Object> close = make(owner, "Close tickets", null);
		Map<String, Object> ofTheOther = make(other, "sync tickets", null);

		MvcTestResult list = WorkflowRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfTheOther = WorkflowRequests.list(mvc, other.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list of the owner").containsExactly(close, sync);
		assertThat(WorkflowRequests.entriesOf(listOfTheOther)).as("the list of the other owner")
			.containsExactly(ofTheOther);
	}

	/** A case-sensitive order puts {@code Alpha} and {@code Gamma} before {@code beta}. */
	@Test
	void listOrdersTheWorkflowsByNameNotCaseSensitiveWhenTheNamesDifferInCase() {
		Owner owner = anOwner();
		Map<String, Object> beta = make(owner, "beta", null);
		Map<String, Object> alpha = make(owner, "Alpha", null);
		Map<String, Object> gamma = make(owner, "Gamma", null);
		Map<String, Object> delta = make(owner, "delta", null);

		MvcTestResult list = WorkflowRequests.list(mvc, owner.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list").containsExactly(alpha, beta, delta, gamma);
	}

	@Test
	void listGivesAnEmptyArrayWhenOnlyAnotherOwnerHasAWorkflow() {
		Owner user = anOwner();
		make(anOwner(), "Sync tickets", null);

		MvcTestResult list = WorkflowRequests.list(mvc, user.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list").isEmpty();
	}

	@Test
	void listGivesOnlyTheOwnWorkflowsWhenTheTenantAdminListsWithoutAllTrue() {
		Owner admin = theTenantAdmin();
		Map<String, Object> own = make(admin, "Sync tickets", null);
		make(anOwner(), "Close tickets", null);

		MvcTestResult list = WorkflowRequests.list(mvc, admin.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list of the tenant admin").containsExactly(own);
	}

	/** The order of the makes is not the order of the names, and the names of 1 owner are not next to each other. */
	@Test
	void listWithAllTrueGivesEachWorkflowOfTheTenantWithItsOwnerWhenTheTenantAdminLists() {
		Owner admin = theTenantAdmin();
		Owner owner = anOwner();
		Owner otherOwner = anOwner();
		Map<String, Object> delta = make(owner, "delta", "Makes a CI for each open ticket.");
		Map<String, Object> beta = make(admin, "beta", null);
		Map<String, Object> gamma = make(otherOwner, "Gamma", null);
		Map<String, Object> alpha = make(owner, "Alpha", null);

		MvcTestResult list = WorkflowRequests.listAll(mvc, admin.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list of the tenant admin with all=true")
			.containsExactly(alpha, beta, delta, gamma);
	}

	/**
	 * The test stores the owners and makes their workflows in the reverse of the correct order, first the workflow with
	 * the missing owner. Thus an order by the user IDs of the owners, by the makes or by the case-sensitive workflow
	 * names gives the reverse order, and only an order by the usernames gives the correct one.
	 */
	@Test
	void listWithAllTrueOrdersByTheUsernameOfTheOwnerAndPutsAMissingOwnerLastWhenTheNamesDifferOnlyInCase() {
		String suffix = HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
		Map<String, Object> withAMissingOwner = make(anOwner(), "SYNC TICKETS", null);
		StoredWorkflows.setMissingOwner(mongo, (String) withAMissingOwner.get("key"));
		withAMissingOwner.put("owner", null);
		Map<String, Object> ofOwnerC = make(anOwnerNamed("ownerc" + suffix), "SYNC tickets", null);
		Map<String, Object> ofOwnerB = make(anOwnerNamed("ownerb" + suffix), "Sync tickets", null);
		Map<String, Object> ofOwnerA = make(anOwnerNamed("ownera" + suffix), "sync tickets", null);

		MvcTestResult list = WorkflowRequests.listAll(mvc, theTenantAdmin().sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list of the tenant admin with all=true")
			.containsExactly(ofOwnerA, ofOwnerB, ofOwnerC, withAMissingOwner);
	}

	/** The OpenCelium user owns a workflow, so it has access to a workflow of the tenant. */
	@Test
	void listWithAllTrueGivesAccessDeniedWhenTheUserIsNotTheTenantAdmin() {
		Owner user = anOwner();
		make(user, "Sync tickets", null);

		MvcTestResult list = WorkflowRequests.listAll(mvc, user.sessionJwt());

		LoginRequests.assertProblem(list, HttpStatus.FORBIDDEN, "access-denied");
	}

	/** The test moves a stored workflow to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void listGivesNoWorkflowOfAnotherTenantWhenTheOwnerOrTheTenantAdminLists() {
		Owner owner = anOwner();
		Map<String, Object> kept = make(owner, "Sync tickets", null);
		Map<String, Object> ofAnotherTenant = make(owner, "Close tickets", null);
		StoredWorkflows.setField(mongo, (String) ofAnotherTenant.get("key"), "tenantId", "another-tenant");

		MvcTestResult list = WorkflowRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfTheAdmin = WorkflowRequests.listAll(mvc, theTenantAdmin().sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list of the owner").containsExactly(kept);
		assertThat(WorkflowRequests.entriesOf(listOfTheAdmin)).as("the list of the tenant admin with all=true")
			.containsExactly(kept);
	}

	/** The owner had the role {@code MEMBER} at the make, and its later session JWT has no role. */
	@Test
	void listNeedsASessionJwtAndNoRoleWhenTheOwnerLists() {
		LoggedInUser user = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		Map<String, Object> own = make(ownerOf(user), "Sync tickets", null);
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, user.userId(), Set.of());

		MvcTestResult list = WorkflowRequests.list(mvc, withoutARole);
		MvcTestResult withoutASession = mvc.get().uri(WorkflowRequests.PATH).exchange();

		assertThat(WorkflowRequests.entriesOf(list)).as("the list without a role").containsExactly(own);
		assertThat(withoutASession).as("the list without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
	}

	/** The deleted sender owns no workflow, and the tenant has a workflow of another owner. */
	@Test
	void listGivesAnEmptyArrayWhenTheSenderWithoutAWorkflowWasDeletedAfterItsLogin() {
		make(anOwner(), "Sync tickets", null);
		LoggedInUser sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(sender.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult list = WorkflowRequests.list(mvc, sender.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list of the deleted sender").isEmpty();
	}

	/**
	 * A text in place of the list {@code order} damages the draft, and an error of the database access could then show
	 * the nodes. An entry holds no part of the draft, so the list still gives each workflow of the owner.
	 */
	@Test
	void listGivesEachEntryAndShowsNoValueOfANodeInTheLogWhenAStoredDraftIsDamaged(CapturedOutput output) {
		Owner owner = anOwner();
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String body = WorkflowFixture.withRequestBody("{ \"text\": \"" + marker + "\" }");
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), body));
		StoredWorkflows.setField(mongo, key, "order", "no list");
		Map<String, Object> close = make(owner, "Close tickets", null);

		MvcTestResult list = WorkflowRequests.list(mvc, owner.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list")
			.containsExactly(close, entry(key, "Sync tickets", null, owner.username()));
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/**
	 * Makes a workflow, which core must keep, and gives the entry that a list must show for it.
	 *
	 * @param description the description; {@code null} for a body without the field
	 */
	private Map<String, Object> make(Owner owner, String name, String description) {
		ObjectNode body = WorkflowFixture.withNode("request_1", REQUEST).put("name", name);
		if (description != null) {
			body.put("description", description);
		}
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), body.toString()));
		return entry(key, name, description, owner.username());
	}

	/** The fields of an entry of the list of the owner or the tenant admin, also a field with {@code null}. */
	private static Map<String, Object> entry(String key, String name, String description, String owner) {
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("key", key);
		entry.put("name", name);
		entry.put("description", description);
		entry.put("owner", owner);
		entry.put("access", "admin");
		return entry;
	}

	/** A new OpenCelium user with the role {@code MEMBER}, logged in, with the username that the database holds. */
	private Owner anOwner() {
		return ownerOf(LoginRequests.logInANewUser(mvc, tenantRunner, documents));
	}

	/** A new OpenCelium user with the username and the role {@code MEMBER}, stored now and logged in. */
	private Owner anOwnerNamed(String username) {
		String password = "Pw-" + UUID.randomUUID();
		UserFixture.aUser(username, password).withRoles(Roles.MEMBER).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of the user %s", username).hasStatusOk();
		return new Owner(LoginRequests.sessionJwtOf(login), username);
	}

	private Owner ownerOf(LoggedInUser user) {
		return new Owner(user.sessionJwt(), LoginRequests.usernameOf(mongo, user));
	}

	/** The default admin of the setup, logged in. */
	private Owner theTenantAdmin() {
		return new Owner(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), SetupContext.DEFAULT_ADMIN_USERNAME);
	}

	/**
	 * An OpenCelium user who makes workflows.
	 *
	 * @param sessionJwt the session JWT of its login
	 * @param username   its username
	 */
	private record Owner(String sessionJwt, String username) {

		@Override
		public String toString() {
			return "Owner[username=" + username + "]";
		}

	}

}
