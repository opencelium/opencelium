package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOfAFailed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The access level of the connector owner on the global variable counts, not the one of the workflow owner or of the
/// sender.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunConnectorReferenceIntegrationTest {

	private static final String INVOKER_FILE = "status-desk.xml";

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunConnectorReferenceIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final String apiKey = "Key-" + UUID.randomUUID();

	private LoggedInUser variableOwner;

	private LoggedInUser connectorOwner;

	private LoggedInUser workflowOwner;

	private String invoker;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void theThreeOwnersAndAnExternalSystemThatAnswers200() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(okJson("{}")));
		variableOwner = aMember();
		connectorOwner = aMember();
		workflowOwner = aMember();
		invoker = uploadTheInvoker(connectorOwner);
	}

	@Test
	void theExternalSystemGetsTheValuesWithTheTextAroundThemWhenOnlyTheConnectorOwnerHasExecuteOnTheVariables() {
		Made deskUrl = makeVariableForTheConnectorOwner("\"" + external.url() + "\"");
		Made team = makeVariableForTheConnectorOwner("8443");
		String connector = makeConnectorForTheWorkflowOwner(connectorOwner, invoker, referenceTo(deskUrl) + "/api",
				"Team " + referenceTo(team) + " & more");
		String workflow = makeWorkflow(Map.of("getStatus_1", getStatus(connector)));
		LoggedInUser sender = aMember();
		assertThat(WorkflowRequests.share(mvc, workflowOwner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, sender), "execute")))
			.as("the share of the workflow").hasStatusOk();

		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, sender.sessionJwt(), workflow);

		assertCompleted(run);
		external.server().verify(1, getRequestedFor(urlEqualTo("/api/status"))
			.withHeader("X-Team", equalTo("Team 8443 & more"))
			.withHeader("X-Api-Key", equalTo(apiKey)));
	}

	/// The 2 connectors have the same global variable. The first node has no connector, and it must send nothing.
	@ParameterizedTest(name = "the new access level: {0}")
	@ValueSource(strings = { "none", "view" })
	void readGivesTheErrorOnlyAtTheNodeOfTheOwnerWithoutExecuteAndNoRequestGoesOutWhenAnotherOwnerHasExecute(
			String level) {
		Made team = makeVariableForTheConnectorOwner("\"blue\"");
		LoggedInUser otherOwner = aMember();
		share(team, otherOwner, "execute");
		share(team, workflowOwner, "execute");
		String usable = makeConnectorForTheWorkflowOwner(team);
		String unusable = makeConnectorForTheWorkflowOwner(otherOwner, uploadTheInvoker(otherOwner), external.url(),
				referenceTo(team));
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("ping_1", """
				{ "type": "request", "method": "GET", "url": "%s/ping" }
				""".formatted(external.url()));
		nodes.put("getStatus_1", getStatus(usable));
		nodes.put("getStatus_2", getStatus(unusable));
		String workflow = makeWorkflow(nodes);
		share(team, otherOwner, level);

		Map<String, Object> run = run(workflow);

		assertThat(errorsOfAFailed(run))
			.extracting(error -> error.get("code"), error -> error.get("alias"), error -> error.get("path"))
			.containsExactly(tuple(NOT_USABLE, "getStatus_2", "/draft/nodes/getStatus_2/connector"));
		assertThat(run).as("the run record").containsEntry("startedAt", null);
		assertThatNoRequestWentOut();
	}

	@Test
	void readGivesTheSameMessageWithTheItemAndTheGlobalVariableWhenTheCausesAreDifferent() {
		Made withoutExecute = makeVariableForTheConnectorOwner("\"blue\"");
		Made deleted = makeVariableForTheConnectorOwner("\"blue\"");
		Made object = makeVariableForTheConnectorOwner("\"blue\"");
		Map<String, String> nodes = new LinkedHashMap<>();
		Map<String, Made> variables = new LinkedHashMap<>();
		for (Made variable : List.of(withoutExecute, deleted, object)) {
			String alias = "getStatus_" + (nodes.size() + 1);
			nodes.put(alias, getStatus(makeConnectorForTheWorkflowOwner(variable)));
			variables.put(alias, variable);
		}
		String workflow = makeWorkflow(nodes);
		share(withoutExecute, connectorOwner, "none");
		StoredGlobalVariables.remove(mongo, deleted.key());
		change(object, "{\"team\": \"blue\"}");

		List<Map<String, Object>> errors = errorsOfAFailed(run(workflow));

		assertThat(errors).extracting(error -> error.get("alias")).containsExactlyInAnyOrderElementsOf(nodes.keySet());
		assertThat(errors).allSatisfy(error -> {
			assertThat(error).containsEntry("code", NOT_USABLE);
			assertThat((String) error.get("message")).contains("team", variables.get(error.get("alias")).name());
		});
		assertThat(errors)
			.extracting(error -> withoutTheName(error, variables))
			.as("the messages without the names").containsOnly(withoutTheName(errors.getFirst(), variables));
		assertThatNoRequestWentOut();
	}

	/// The run record must not show the global variables of a connector that the workflow owner cannot use.
	@Test
	void readGivesOnlyConnectorNotUsableAtTheNodeWhenTheWorkflowOwnerHasNoExecuteOnTheConnector() {
		Made hidden = makeVariableForTheConnectorOwner("\"blue\"");
		Made shown = makeVariableForTheConnectorOwner("\"blue\"");
		String withoutExecute = makeConnectorForTheWorkflowOwner(hidden);
		String withExecute = makeConnectorForTheWorkflowOwner(shown);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getStatus_1", getStatus(withoutExecute));
		nodes.put("getStatus_2", getStatus(withExecute));
		String workflow = makeWorkflow(nodes);
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, workflowOwner, "none", withoutExecute);
		share(hidden, connectorOwner, "none");
		share(shown, connectorOwner, "none");

		Map<String, Object> run = run(workflow);

		assertThat(errorsOfAFailed(run)).extracting(error -> error.get("code"), error -> error.get("alias"))
			.containsExactly(tuple("connector-not-usable", "getStatus_1"), tuple(NOT_USABLE, "getStatus_2"));
		assertThat(run.toString()).as("the run record").doesNotContain(hidden.name());
	}

	@Test
	void readGivesValuesMissingOnlyAtTheNodeWithAUsableReferenceWhenARequiredItemOfEachConnectorHasNoValue() {
		Made unusable = makeVariableForTheConnectorOwner("\"blue\"");
		Made usable = makeVariableForTheConnectorOwner("\"blue\"");
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getStatus_1", getStatus(makeConnectorForTheWorkflowOwner(unusable)));
		nodes.put("getStatus_2", getStatus(makeConnectorForTheWorkflowOwner(usable)));
		String workflow = makeWorkflow(nodes);
		share(unusable, connectorOwner, "none");
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, connectorOwner.sessionJwt(),
				InvokerRequests.xmlFile(INVOKER_FILE,
						invokerFile("<item name=\"region\" access=\"public\" required=\"true\"/>")))))
			.as("the replaced invoker").containsExactly(invoker);

		Map<String, Object> run = run(workflow);

		assertThat(errorsOfAFailed(run)).extracting(error -> error.get("code"), error -> error.get("alias"))
			.containsExactly(tuple(NOT_USABLE, "getStatus_1"), tuple("values-missing", "getStatus_2"));
		assertThatNoRequestWentOut();
	}

	/// Only the database has the new role: the connector owner does not log in again.
	@Test
	void theExternalSystemGetsTheValueOnlyUntilTheRoleEndsWhenTheStoredConnectorOwnerIsATenantAdminWithoutAnEntry() {
		Made team = makeVariableForTheConnectorOwner("\"blue\"");
		String workflow = makeWorkflow(Map.of("getStatus_1", getStatus(makeConnectorForTheWorkflowOwner(team))));
		share(team, connectorOwner, "none");
		setTheRolesOfTheConnectorOwner("[\"ADMIN\", \"MEMBER\"]");

		assertCompleted(run(workflow));
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader("X-Team", equalTo("blue")));

		external.server().resetRequests();
		setTheRolesOfTheConnectorOwner("[\"MEMBER\"]");

		assertThat(errorsOfAFailed(run(workflow))).extracting(error -> error.get("code")).containsExactly(NOT_USABLE);
		assertThatNoRequestWentOut();
	}

	/// The new host is the same server, so a request that the engine sends by mistake arrives there.
	@Test
	void readGivesNewAddressAndNoRequestGoesOutUntilTheConnectorOwnerAcceptsTheAddressWhenTheVariableHasANewHost() {
		Made deskUrl = makeVariableForTheConnectorOwner("\"" + external.url() + "\"");
		String connector = makeConnectorForTheWorkflowOwner(connectorOwner, invoker, referenceTo(deskUrl), "blue");
		String workflow = makeWorkflow(Map.of("getStatus_1", getStatus(connector)));
		change(deskUrl, "\"" + external.localhostUrl() + "\"");

		Map<String, Object> refused = run(workflow);

		assertThat(errorsOfAFailed(refused))
			.extracting(error -> error.get("code"), error -> error.get("alias"), error -> error.get("path"))
			.containsExactly(tuple("new-address", "getStatus_1", "/draft/nodes/getStatus_1/url"));
		assertThatNoRequestWentOut();

		assertThat(ConnectorRequests.changeValues(mvc, connectorOwner.sessionJwt(), connector, "\"1\"",
				"{\"acceptAddresses\": true}"))
			.as("the acceptance of the connector owner").hasStatusOk();
		assertCompleted(run(workflow));
		external.server().verify(1, getRequestedFor(urlEqualTo("/status"))
			.withHeader(HttpHeaders.HOST, equalTo(external.localhostUrl().replace("http://", "")))
			.withHeader("X-Api-Key", equalTo(apiKey)));
	}

	private static String withoutTheName(Map<String, Object> error, Map<String, Made> variables) {
		return ((String) error.get("message")).replace(variables.get(error.get("alias")).name(), "NAME");
	}

	private static void assertCompleted(Map<String, Object> run) {
		assertThat(errorsOf(run)).as("the errors of the run").isEmpty();
		assertThat(run).as("the run record").containsEntry("state", "completed");
	}

	private static void assertThatNoRequestWentOut() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	private Map<String, Object> run(String workflow) {
		return RunRequests.startAndAwaitTheEnd(mvc, workflowOwner.sessionJwt(), workflow);
	}

	private Made makeVariableForTheConnectorOwner(String valueJson) {
		String name = GlobalVariableRequests.aName();
		Made variable = new Made(GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc,
				variableOwner.sessionJwt(), GlobalVariableRequests.body(name, valueJson).toString())), name);
		share(variable, connectorOwner, "execute");
		return variable;
	}

	private void share(Made variable, LoggedInUser user, String level) {
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, user, level, variable.key());
	}

	private void change(Made variable, String valueJson) {
		assertThat(GlobalVariableRequests.change(mvc, variableOwner.sessionJwt(), variable.key(), "\"1\"",
				"{\"value\": " + valueJson + "}"))
			.as("the change of the global variable").hasStatusOk();
	}

	private String uploadTheInvoker(LoggedInUser owner) {
		return InvokerChanges.upload(mvc, owner, INVOKER_FILE, invokerFile(""));
	}

	private static String invokerFile(String moreItems) {
		return InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"public\"/>" + moreItems);
	}

	private String makeConnectorForTheWorkflowOwner(Made team) {
		return makeConnectorForTheWorkflowOwner(connectorOwner, invoker, external.url(), referenceTo(team));
	}

	private String makeConnectorForTheWorkflowOwner(LoggedInUser owner, String invoker, String url, String team) {
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk " + UUID.randomUUID(), invoker, Map.of("url", url, "team", team, "apiKey", apiKey))
			.toString()));
		ConnectorRequests.shareEach(mvc, mongo, owner, workflowOwner, "execute", connector);
		return connector;
	}

	private String makeWorkflow(Map<String, String> nodes) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, workflowOwner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).toString()));
	}

	private static String getStatus(String connector) {
		return """
				{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET", "url": "{url}/status",
				  "request": { "header": { "X-Api-Key": "{apiKey}", "X-Team": "{team}" } } }
				""".formatted(connector);
	}

	private void setTheRolesOfTheConnectorOwner(String rolesJson) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), connectorOwner.userId(),
				"{\"roles\": " + rolesJson + "}"))
			.as("the change of the roles").hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private static String referenceTo(Made variable) {
		return "{#global." + variable.name() + "}";
	}

	private record Made(String key, String name) {

	}

}
