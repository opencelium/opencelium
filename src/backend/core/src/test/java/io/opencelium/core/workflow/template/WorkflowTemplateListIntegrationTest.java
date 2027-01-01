package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowTemplateListIntegrationTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateListIntegrationTest.class, () -> dataDir);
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

	/// The list with `all=true` gives each workflow template of the tenant, also of another test.
	@BeforeEach
	void removeEachWorkflowTemplate() {
		mongo.getCollection(WorkflowTemplateRequests.COLLECTION).deleteMany(new Document());
	}

	@Test
	void listGivesOnlyTheFieldsOfAnEntryWhenTheWorkflowTemplateHasPlacesAndADraft() {
		LoggedInUser owner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Tickets Prod");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Objects Prod");
		String workflow = makeWorkflow(owner, WorkflowFixture.withEachNodeType(tickets, objects));
		ObjectNode request = WorkflowTemplateRequests.body("Tickets to CMDB", workflow).put("description", "Each day.");
		request.putObject("connectors").put(tickets, "ticketSystem");
		String key = WorkflowTemplateRequests
			.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), request.toString()));

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, owner.sessionJwt());

		assertThat(list).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(WorkflowRequests.entriesOf(list)).containsExactly(Map.of("key", key, "name", "Tickets to CMDB",
				"description", "Each day.", "owner", LoginRequests.usernameOf(mongo, owner), "access", "admin",
				"connectors", Map.of("ticketSystem", Map.of("invoker", "Connector Desk"), "connector_1",
						Map.of("invoker", "Connector Desk"))));
	}

	@Test
	void listGivesNullForAMissingDescriptionAndAMissingInvokerNameWhenTheTemplateFileHasNone() {
		LoggedInUser owner = aMember();
		Map<String, @Nullable String> places = new HashMap<>();
		places.put("ticketSystem", null);
		String key = WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.upload(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests
					.file("Tickets to CMDB", places, WorkflowFixture.withNode("getTickets_1", """
							{ "type": "operation", "connector": "ticketSystem", "method": "GET", "url": "{url}/tickets" }
							"""))
					.toString()));

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, owner.sessionJwt());

		Map<String, @Nullable Object> withoutAnInvoker = new HashMap<>();
		withoutAnInvoker.put("invoker", null);
		assertThat(WorkflowRequests.entriesOf(list)).singleElement()
			.isEqualTo(entry(key, "Tickets to CMDB", owner, Map.of("ticketSystem", withoutAnInvoker)));
	}

	@Test
	void listGivesOnlyTheOwnWorkflowTemplatesWhenTheUserHasAccessToTheWorkflowOfAnotherOne() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, other), "admin")))
			.as("the share of the workflow")
			.hasStatusOk();
		String key = WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.body("Tickets to CMDB", workflow).toString()));

		MvcTestResult listOfTheOtherBefore = WorkflowTemplateRequests.list(mvc, other.sessionJwt());
		Map<String, @Nullable Object> ofTheOther = make(other, "tickets to cmdb");
		MvcTestResult listOfTheOther = WorkflowTemplateRequests.list(mvc, other.sessionJwt());
		MvcTestResult listOfTheOwner = WorkflowTemplateRequests.list(mvc, owner.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(listOfTheOtherBefore)).as("the first list of the other user").isEmpty();
		assertThat(WorkflowRequests.entriesOf(listOfTheOther)).as("the list of the other user")
			.containsExactly(ofTheOther);
		assertThat(WorkflowRequests.entriesOf(listOfTheOwner)).as("the list of the owner")
			.containsExactly(entry(key, "Tickets to CMDB", owner, Map.of()));
	}

	@ParameterizedTest(name = "for everyone: {0}, {1}")
	@CsvSource({ "false, view", "false, edit", "false, delete", "false, admin", "true, view", "true, edit",
			"true, delete" })
	void listGivesTheWorkflowTemplateOfTheOwnerWithTheLevelOfTheUserWhenAnEntryGivesIt(boolean everyone,
			String level) {
		LoggedInUser owner = aMember();
		LoggedInUser user = aMember();
		Map<String, @Nullable Object> shared = make(owner, "Tickets to CMDB");
		if (everyone) {
			WorkflowTemplateRequests.shareWithEveryone(mvc, owner, level, (String) shared.get("key"));
		}
		else {
			share(owner, user, level, shared);
		}

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, user.sessionJwt());

		shared.put("access", level);
		assertThat(WorkflowRequests.entriesOf(list)).containsExactly(shared);
	}

	@Test
	void listGivesTheOwnAndTheSharedOnesInTheOrderOfTheNamesWhenOtherOnesGiveTheUserNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser user = aMember();
		Map<String, @Nullable Object> gamma = make(owner, "Gamma");
		Map<String, @Nullable Object> beta = make(user, "beta");
		Map<String, @Nullable Object> alpha = make(owner, "Alpha");
		make(owner, "delta");
		share(owner, aMember(), "admin", make(owner, "epsilon"));
		share(owner, user, "edit", alpha);
		WorkflowTemplateRequests.shareWithEveryone(mvc, owner, "view", (String) gamma.get("key"));

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, user.sessionJwt());

		alpha.put("access", "edit");
		gamma.put("access", "view");
		assertThat(WorkflowRequests.entriesOf(list)).containsExactly(alpha, beta, gamma);
	}

	@Test
	void listGivesTheTenantAdminAdminInAccessWhenTheEntryIsOnlyView() {
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		LoggedInUser owner = aMember();
		Map<String, @Nullable Object> shared = make(owner, "Tickets to CMDB");
		share(owner, admin, "view", shared);

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, admin.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).containsExactly(shared);
	}

	/// A case-sensitive order puts `Alpha` and `Gamma` before `beta`.
	@Test
	void listOrdersByTheNameNotCaseSensitiveWhenTheNamesDifferInCase() {
		LoggedInUser owner = aMember();
		Map<String, @Nullable Object> beta = make(owner, "beta");
		Map<String, @Nullable Object> alpha = make(owner, "Alpha");
		Map<String, @Nullable Object> gamma = make(owner, "Gamma");
		Map<String, @Nullable Object> delta = make(owner, "delta");

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, owner.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).containsExactly(alpha, beta, delta, gamma);
	}

	@Test
	void listGivesTheTenantAdminTheOthersOnlyWithAllTrueWhenOtherOwnersHaveWorkflowTemplates() {
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		Map<String, @Nullable Object> gamma = make(aMember(), "Gamma");
		Map<String, @Nullable Object> beta = make(admin, "beta");
		Map<String, @Nullable Object> alpha = make(aMember(), "Alpha");

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, admin.sessionJwt());
		MvcTestResult listOfAll = WorkflowTemplateRequests.listAll(mvc, admin.sessionJwt());

		assertThat(WorkflowRequests.entriesOf(list)).as("the list").containsExactly(beta);
		assertThat(WorkflowRequests.entriesOf(listOfAll)).as("the list with all=true")
			.containsExactly(alpha, beta, gamma);
	}

	/// The test makes them in the reverse of the correct order. Thus an order by the user IDs, by the makes or by the
	/// case-sensitive names gives the reverse order.
	@Test
	void listWithAllTrueOrdersByTheUsernameAndPutsAMissingOwnerLastWhenTheNamesDifferOnlyInCase() {
		String suffix = HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
		Map<String, @Nullable Object> withAMissingOwner = make(aMember(), "SYNC TICKETS");
		WorkflowTemplateRequests.setField(mongo, (String) withAMissingOwner.get("key"), "owner",
				new ObjectId().toHexString());
		withAMissingOwner.put("owner", null);
		Map<String, @Nullable Object> ofOwnerC = make(aMemberNamed("ownerc" + suffix), "SYNC tickets");
		Map<String, @Nullable Object> ofOwnerB = make(aMemberNamed("ownerb" + suffix), "Sync tickets");
		Map<String, @Nullable Object> ofOwnerA = make(aMemberNamed("ownera" + suffix), "sync tickets");

		MvcTestResult list = WorkflowTemplateRequests.listAll(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(WorkflowRequests.entriesOf(list)).containsExactly(ofOwnerA, ofOwnerB, ofOwnerC, withAMissingOwner);
	}

	@Test
	void listWithAllTrueGivesAccessDeniedWhenTheUserIsNotTheTenantAdmin() {
		LoggedInUser user = aMember();
		make(user, "Tickets to CMDB");

		LoginRequests.assertProblem(WorkflowTemplateRequests.listAll(mvc, user.sessionJwt()), HttpStatus.FORBIDDEN,
				"access-denied");
	}

	/// The self-host mode has only 1 tenant, so the test moves a stored workflow template to another one.
	@Test
	void listGivesNoWorkflowTemplateOfAnotherTenantWhenTheOwnerOrTheTenantAdminLists() {
		LoggedInUser owner = aMember();
		Map<String, @Nullable Object> kept = make(owner, "Tickets to CMDB");
		Map<String, @Nullable Object> elsewhere = make(owner, "Tickets Berlin");
		WorkflowTemplateRequests.setField(mongo, (String) elsewhere.get("key"), "tenantId", "another-tenant");

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, owner.sessionJwt());
		MvcTestResult listOfAll = WorkflowTemplateRequests.listAll(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(WorkflowRequests.entriesOf(list)).as("the list of the owner").containsExactly(kept);
		assertThat(WorkflowRequests.entriesOf(listOfAll)).as("the list with all=true").containsExactly(kept);
	}

	@Test
	void listNeedsASessionJwtAndNoRoleWhenTheOwnerLists() {
		LoggedInUser owner = aMember();
		Map<String, @Nullable Object> own = make(owner, "Tickets to CMDB");
		String withoutARole = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, owner.userId(), Set.of());

		MvcTestResult list = WorkflowTemplateRequests.list(mvc, withoutARole);
		MvcTestResult withoutASession = mvc.get().uri(WorkflowTemplateRequests.PATH).exchange();

		assertThat(WorkflowRequests.entriesOf(list)).as("the list without a role").containsExactly(own);
		assertThat(withoutASession).as("the list without a session JWT").hasStatus(HttpStatus.UNAUTHORIZED);
	}

	/// Without the index, the condition of the list reads each workflow template of the tenant.
	@Test
	void theDatabaseHasAnIndexOnTheTenantAndTheAclEntriesWhenCoreKeepsAWorkflowTemplate() {
		make(aMember(), "Tickets to CMDB");

		List<IndexInfo> indexes = mongo.indexOps(WorkflowTemplateRequests.COLLECTION).getIndexInfo();

		assertThat(indexes).filteredOn(index -> {
			List<String> fields = index.getIndexFields().stream().map(IndexField::getKey).toList();
			return fields.size() > 1 && fields.getFirst().equals("tenantId") && fields.get(1).startsWith("acl.");
		}).singleElement().satisfies(index -> assertThat(index.isUnique()).as("unique").isFalse());
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser aMemberNamed(String username) {
		String password = "Pw-" + UUID.randomUUID();
		UserDocument user = UserFixture.aUser(username, password)
			.withRoles(Roles.MEMBER)
			.storeIn(tenantRunner, documents);
		return new LoggedInUser(user.id(), LoginRequests.sessionJwtOf(LoginRequests.logIn(mvc, username, password)));
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private Map<String, @Nullable Object> make(LoggedInUser owner, String name) {
		return entry(WorkflowTemplateRequests.makeWithName(mvc, owner, name), name, owner, Map.of());
	}

	private void share(LoggedInUser owner, LoggedInUser user, String level, Map<String, @Nullable Object> entry) {
		WorkflowTemplateRequests.shareWith(mvc, mongo, owner, user, level, (String) entry.get("key"));
	}

	private Map<String, @Nullable Object> entry(String key, String name, LoggedInUser owner,
			Map<String, ?> connectors) {
		Map<String, @Nullable Object> entry = new HashMap<>();
		entry.put("key", key);
		entry.put("name", name);
		entry.put("description", null);
		entry.put("owner", LoginRequests.usernameOf(mongo, owner));
		entry.put("access", "admin");
		entry.put("connectors", connectors);
		return entry;
	}

}
