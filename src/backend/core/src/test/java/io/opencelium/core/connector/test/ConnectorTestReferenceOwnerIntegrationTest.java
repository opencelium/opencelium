package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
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
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/// The access level of the connector owner on the global variable counts, whoever tests the connector.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorTestReferenceOwnerIntegrationTest {

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestReferenceOwnerIntegrationTest.class, () -> dataDir);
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

	private final String variableName = GlobalVariableRequests.aName();

	private LoggedInUser variableOwner;

	private LoggedInUser connectorOwner;

	private LoggedInUser tester;

	private String variable;

	private String connector;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void aConnectorWithTheGlobalVariableOfAnotherOwnerAndATesterWithExecuteOnOnlyTheConnector() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		variableOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		connectorOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		tester = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, variableOwner.sessionJwt(),
				GlobalVariableRequests.body(variableName, "\"" + external.url() + "/tenant-7\"").toString()));
		shareTheVariable(connectorOwner, "execute");
		connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, connectorOwner.sessionJwt(),
				ConnectorRequests.body("Desk", InvokerChanges.upload(mvc, connectorOwner, "status-desk.xml",
						InvokerFiles.statusDesk("{url}/status", true, "")),
						Map.of("url", "{#global." + variableName + "}", "apiKey", apiKey))
					.toString()));
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, tester, "execute", connector);
	}

	@Test
	void connectorTestSendsTheValueWhenTheTesterHasExecuteOnOnlyTheConnector() {
		assertThat(GlobalVariableRequests.read(mvc, tester.sessionJwt(), variable))
			.as("the read of the global variable by the tester").hasStatus(HttpStatus.NOT_FOUND);

		MvcTestResult test = testAs(tester);

		assertThatTheTestSentTheValue(test);
	}

	@ParameterizedTest(name = "the new access level: {0}")
	@ValueSource(strings = { "none", "view" })
	void connectorTestGivesStatus409ToEachTesterWhenTheConnectorOwnerLosesExecuteOnTheGlobalVariable(String level) {
		shareTheVariable(tester, "execute");
		shareTheVariable(connectorOwner, level);

		for (String sessionJwt : new String[] { tester.sessionJwt(), connectorOwner.sessionJwt(),
				LoginRequests.sessionJwtOfTheDefaultAdmin(mvc) }) {
			MvcTestResult test = ConnectorRequests.test(mvc, sessionJwt, connector);

			LoginRequests.assertProblem(test, HttpStatus.CONFLICT, NOT_USABLE);
			assertThat(detailOf(test)).as("the message").contains("url", variableName);
		}
		assertThatNoRequestWentOut();
	}

	/// Another message would show to the tester that a global variable without access exists.
	@Test
	void connectorTestGivesTheMessageForADeletedGlobalVariableWhenTheConnectorOwnerLosesExecute() {
		shareTheVariable(connectorOwner, "none");
		MvcTestResult withoutExecute = testAs(tester);
		StoredGlobalVariables.remove(mongo, variable);

		MvcTestResult deleted = testAs(tester);

		LoginRequests.assertProblem(withoutExecute, HttpStatus.CONFLICT, NOT_USABLE);
		LoginRequests.assertProblem(deleted, HttpStatus.CONFLICT, NOT_USABLE);
		assertThat(detailOf(withoutExecute)).isEqualTo(detailOf(deleted));
	}

	/// Only the database has the new role: the connector owner does not log in again.
	@Test
	void connectorTestSendsTheValueOnlyUntilTheRoleEndsWhenTheStoredConnectorOwnerIsATenantAdminWithoutAnEntry() {
		shareTheVariable(connectorOwner, "none");
		setTheRolesOfTheConnectorOwner("[\"ADMIN\", \"MEMBER\"]");

		assertThatTheTestSentTheValue(testAs(tester));

		external.server().resetRequests();
		setTheRolesOfTheConnectorOwner("[\"MEMBER\"]");

		LoginRequests.assertProblem(testAs(tester), HttpStatus.CONFLICT, NOT_USABLE);
		assertThatNoRequestWentOut();
	}

	private void shareTheVariable(LoggedInUser user, String level) {
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, user, level, variable);
	}

	private void setTheRolesOfTheConnectorOwner(String rolesJson) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), connectorOwner.userId(),
				"{\"roles\": " + rolesJson + "}"))
			.as("the change of the roles").hasStatusOk();
	}

	private MvcTestResult testAs(LoggedInUser sender) {
		return ConnectorRequests.test(mvc, sender.sessionJwt(), connector);
	}

	private void assertThatTheTestSentTheValue(MvcTestResult test) {
		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
		external.server().verify(1,
				getRequestedFor(urlEqualTo("/tenant-7/status")).withHeader("X-Api-Key", equalTo(apiKey)));
	}

	private static void assertThatNoRequestWentOut() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	private static String detailOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.detail");
	}

}
