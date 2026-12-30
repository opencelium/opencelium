package io.opencelium.core.variables.edit;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableInConnectorHiddenIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableInConnectorHiddenIntegrationTest.class, () -> dataDir);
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
	SecretProvider secrets;

	private LoggedInUser owner;

	private LoggedInUser ben;

	private LoggedInUser carl;

	private String name;

	private String key;

	@BeforeEach
	void aGlobalVariableThatTwoOtherUsersCanUse() {
		owner = aMember();
		ben = aMember();
		carl = aMember();
		name = GlobalVariableRequests.aName();
		key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"blue\"").toString()));
		share(ben, "execute");
		share(carl, "execute");
	}

	@Test
	void deleteNamesOnlyTheConnectorsThatTheSenderCanReadWhenConnectorsOfThreeOwnersUseTheVariable() {
		String ofTheOwner = makeConnector(owner, "Desk Prod");
		String ofBen = makeConnector(ben, "Desk Of Ben");
		String ofCarl = makeConnector(carl, "Desk Of Carl");
		ConnectorRequests.shareEach(mvc, mongo, ben, owner, "view", ofBen);
		share(ben, "delete");

		MvcTestResult byTheOwner = delete(owner.sessionJwt());
		MvcTestResult byBen = delete(ben.sessionJwt());
		MvcTestResult byTheAdmin = delete(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		GlobalVariableRequests.assertInUse(byTheOwner, Map.of(),
				Map.of(ofTheOwner, "Desk Prod", ofBen, "Desk Of Ben"), 1);
		assertThat(LoginRequests.bodyOf(byTheOwner)).as("the response to the owner")
			.doesNotContain(ofCarl, "Desk Of Carl", ben.userId(), carl.userId(), LoginRequests.usernameOf(mongo, ben),
					LoginRequests.usernameOf(mongo, carl));
		GlobalVariableRequests.assertInUse(byBen, Map.of(), Map.of(ofBen, "Desk Of Ben"), 2);
		GlobalVariableRequests.assertInUse(byTheAdmin, Map.of(),
				Map.of(ofTheOwner, "Desk Prod", ofBen, "Desk Of Ben", ofCarl, "Desk Of Carl"), 0);
	}

	@Test
	void deleteCountsTheOtherWorkflowsAndTheOtherConnectorsTogetherWhenBothUseTheVariable() {
		String workflow = makeWorkflow(owner, "Sync tickets");
		String connector = makeConnector(owner, "Desk Prod");
		makeWorkflow(ben, "Close tickets");
		makeConnector(ben, "Desk Of Ben");
		makeConnector(carl, "Desk Of Carl");

		MvcTestResult delete = delete(owner.sessionJwt());

		GlobalVariableRequests.assertInUse(delete, Map.of(workflow, "Sync tickets"), Map.of(connector, "Desk Prod"),
				3);
	}

	@Test
	void changeOnlyCountsTheConnectorAndKeepsNothingWhenTheSenderCannotReadTheConnector() {
		String workflow = makeWorkflow(owner, "Sync tickets");
		makeWorkflow(ben, "Close tickets");
		String connector = makeConnector(ben, "Desk Of Ben");
		StoredGlobalVariables storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		Document before = storage.variable(key);

		MvcTestResult newName = change("{ \"name\": \"" + GlobalVariableRequests.aName() + "\" }");
		MvcTestResult secret = change(
				"{ \"secret\": true, \"value\": \"red\", \"addresses\": [ \"https://desk.example.com\" ] }");
		MvcTestResult limit = change(GlobalVariableRequests.limitChange(workflow));

		GlobalVariableRequests.assertInUse(newName, Map.of(workflow, "Sync tickets"), Map.of(), 2);
		GlobalVariableRequests.assertInUse(secret, Map.of(workflow, "Sync tickets"), Map.of(), 2);
		GlobalVariableRequests.assertInUse(limit, Map.of(), Map.of(), 2);
		for (MvcTestResult refused : List.of(newName, secret, limit)) {
			assertThat(LoginRequests.bodyOf(refused)).as("the error response").doesNotContain(connector, "Desk Of Ben");
		}
		assertThat(storage.variable(key)).as("the stored global variable").isEqualTo(before);
	}

	@Test
	void deleteStillCountsTheConnectorWhenItsOwnerLostTheAccessToTheVariable() {
		makeConnector(ben, "Desk Of Ben");
		share(ben, "none");

		GlobalVariableRequests.assertInUse(delete(owner.sessionJwt()), Map.of(), Map.of(), 1);
	}

	/// Such a sender must not learn from the response that a connector uses the global variable.
	@Test
	void deleteGivesNoUseToASenderBelowTheAccessLevelDeleteWhenAConnectorUsesTheVariable() {
		String connector = makeConnector(owner, "Desk Prod");
		share(ben, "edit");
		share(carl, "none");

		MvcTestResult byTheEditor = delete(ben.sessionJwt());
		MvcTestResult withoutAccess = delete(carl.sessionJwt());
		MvcTestResult byTheOwner = delete(owner.sessionJwt());

		LoginRequests.assertProblem(byTheEditor, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, "global-variable-not-found");
		for (MvcTestResult refused : List.of(byTheEditor, withoutAccess)) {
			assertThat(refused).bodyJson().doesNotHavePath("$.connectors").doesNotHavePath("$.hidden");
		}
		GlobalVariableRequests.assertInUse(byTheOwner, Map.of(), Map.of(connector, "Desk Prod"), 0);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private void share(LoggedInUser user, String level) {
		GlobalVariableRequests.shareWith(mvc, mongo, owner, user, level, key);
	}

	private String makeConnector(LoggedInUser user, String connectorName) {
		return ConnectorRequests.makeFromTheConnectorDesk(mvc, user,
				ConnectorRequests.uploadTheConnectorDesk(mvc, user), connectorName,
				Map.of("team", "{#global." + name + "}"));
	}

	private String makeWorkflow(LoggedInUser user, String workflowName) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, user.sessionJwt(),
				WorkflowFixture.withRequestBody(workflowName, "\"{#global." + name + "}\"")));
	}

	private MvcTestResult delete(String sessionJwt) {
		return GlobalVariableRequests.delete(mvc, sessionJwt, key);
	}

	private MvcTestResult change(String body) {
		return GlobalVariableRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, body);
	}

}
