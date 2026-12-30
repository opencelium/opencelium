package io.opencelium.core.variables.edit;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class GlobalVariableInConnectorIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private enum BreakingChange {

		A_NEW_NAME,

		OTHER_CAPITAL_LETTERS_IN_THE_NAME,

		SECRET,

		A_WORKFLOW_LIMIT

	}

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, GlobalVariableInConnectorIntegrationTest.class, () -> dataDir);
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

	private StoredGlobalVariables storage;

	private LoggedInUser owner;

	private String invoker;

	@BeforeEach
	void aMemberWithAnInvoker() {
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
	}

	@Test
	void deleteGivesInUseWithTheKeyAndTheNameOfTheConnectorAndDeletesNothingWhenAConnectorUsesTheVariable() {
		Made variable = makeVariable();
		String connector = makeConnector("Desk Prod", Map.of("url", referenceTo(variable) + "/api"));
		Document before = storage.variable(variable.key());

		MvcTestResult delete = delete(variable);

		GlobalVariableRequests.assertInUse(delete, Map.of(), Map.of(connector, "Desk Prod"), 0);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
	}

	@ParameterizedTest
	@EnumSource(BreakingChange.class)
	void changeGivesInUseWithTheConnectorAndKeepsNothingWhenItBreaksTheReferenceOfAConnector(BreakingChange change) {
		Made variable = makeVariable();
		String connector = makeConnector("Desk Prod", Map.of("url", referenceTo(variable)));
		String newValue = "https://" + UUID.randomUUID() + ".example.com";
		String body = bodyOf(change, variable, newValue);
		Document before = storage.variable(variable.key());
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult response = change(variable, FIRST_ETAG, body);

		GlobalVariableRequests.assertInUse(response, Map.of(), Map.of(connector, "Desk Prod"), 0);
		assertThat(LoginRequests.bodyOf(response)).as("the error response").doesNotContain(newValue);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
		assertThat(storage.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	/// Core refuses a reference to a secret global variable in a public item.
	@Test
	void changeAndDeleteGiveInUseAndKeepTheSecretWhenAConnectorNamesASecretVariable() {
		Made removed = makeVariable();
		String connector = makeConnector("Desk Prod", Map.of("team", referenceTo(removed)));
		StoredGlobalVariables.remove(mongo, removed.key());
		String value = "Key-" + UUID.randomUUID();
		Made variable = new Made(removed.name(), GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc,
				owner.sessionJwt(),
				GlobalVariableRequests.secretBody(removed.name(), value, "https://desk.example.com").toString())));
		Document before = storage.variable(variable.key());

		MvcTestResult change = change(variable, FIRST_ETAG, "{ \"secret\": false, \"value\": \"blue\" }");
		MvcTestResult delete = delete(variable);

		GlobalVariableRequests.assertInUse(change, Map.of(), Map.of(connector, "Desk Prod"), 0);
		GlobalVariableRequests.assertInUse(delete, Map.of(), Map.of(connector, "Desk Prod"), 0);
		assertThat(storage.variable(variable.key())).as("the stored global variable").isEqualTo(before);
		assertThat(storage.plaintextOf(storage.secretIdOf(variable.key()))).as("the value in the secret storage")
			.isEqualTo(value);
	}

	@Test
	void changeGivesOkForANewValueAndANewDescriptionButInUseForANewNameWhenAConnectorUsesTheVariable() {
		Made variable = makeVariable();
		String connector = makeConnector("Desk Prod", Map.of("team", referenceTo(variable)));

		MvcTestResult permitted = change(variable, FIRST_ETAG,
				"{ \"name\": \"" + variable.name() + "\", \"secret\": false, \"workflows\": null, \"value\": \"red\","
						+ " \"description\": \"The team of the desk.\" }");
		MvcTestResult read = GlobalVariableRequests.read(mvc, owner.sessionJwt(), variable.key());
		MvcTestResult newName = change(variable, SECOND_ETAG,
				"{ \"name\": \"" + GlobalVariableRequests.aName() + "\" }");

		assertThat(permitted).as("the change that breaks no reference").hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.value").isEqualTo("red");
		assertThat(read).bodyJson().extractingPath("$.description").isEqualTo("The team of the desk.");
		GlobalVariableRequests.assertInUse(newName, Map.of(), Map.of(connector, "Desk Prod"), 0);
	}

	@Test
	void deleteGivesNoContentOnlyAfterTheLastConnectorThatUsesTheVariableIsDeleted() {
		Made variable = makeVariable();
		String first = makeConnector("Desk Prod", Map.of("team", referenceTo(variable)));
		String second = makeConnector("Desk Test", Map.of("team", referenceTo(variable)));

		MvcTestResult withBoth = delete(variable);
		deleteConnector(first);
		MvcTestResult withTheSecond = delete(variable);
		deleteConnector(second);
		MvcTestResult withNone = delete(variable);

		GlobalVariableRequests.assertInUse(withBoth, Map.of(), Map.of(first, "Desk Prod", second, "Desk Test"), 0);
		GlobalVariableRequests.assertInUse(withTheSecond, Map.of(), Map.of(second, "Desk Test"), 0);
		assertThat(withNone).as("the delete without a connector").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(storage.findVariable(variable.key())).as("the stored global variable").isNull();
	}

	@Test
	void deleteGivesInUseOnlyForTheVariableOfTheNewReferenceWhenAChangeOfTheValuesReplacesTheReference() {
		Made first = makeVariable();
		Made second = makeVariable();
		String connector = makeConnector("Desk Prod", Map.of("team", referenceTo(first)));

		MvcTestResult firstBefore = delete(first);
		assertThat(ConnectorRequests.changeValues(mvc, owner.sessionJwt(), connector, FIRST_ETAG,
				"{ \"values\": { \"team\": \"" + referenceTo(second) + "\" } }"))
			.as("the change of the values").hasStatusOk();
		MvcTestResult firstAfter = delete(first);
		MvcTestResult secondAfter = delete(second);

		GlobalVariableRequests.assertInUse(firstBefore, Map.of(), Map.of(connector, "Desk Prod"), 0);
		assertThat(firstAfter).as("the delete without a reference").hasStatus(HttpStatus.NO_CONTENT);
		GlobalVariableRequests.assertInUse(secondAfter, Map.of(), Map.of(connector, "Desk Prod"), 0);
	}

	@Test
	void deleteNamesTheConnectorOneTimeWhenMoreThanOneValueHasTheReference() {
		Made variable = makeVariable();
		String connector = makeConnector("Desk Prod", Map.of("team", referenceTo(variable), "label",
				"Desk " + referenceTo(variable) + " and " + referenceTo(variable)));

		GlobalVariableRequests.assertInUse(delete(variable), Map.of(), Map.of(connector, "Desk Prod"), 0);
	}

	/// 2 global variables with names that differ only in the case cannot exist at the same time.
	@Test
	void deleteNamesOnlyTheConnectorWithTheExactNameWhenOtherConnectorsNameASimilarOne() {
		Made removed = makeVariable();
		makeConnector("Desk Case", Map.of("team", referenceTo(removed)));
		StoredGlobalVariables.remove(mongo, removed.key());
		Made variable = makeVariable(removed.name().toUpperCase(Locale.ROOT));
		makeConnector("Desk Longer", Map.of("team", referenceTo(makeVariable(variable.name() + "-2"))));
		String exact = makeConnector("Desk Prod", Map.of("team", referenceTo(variable)));

		MvcTestResult withTheExactName = delete(variable);
		deleteConnector(exact);
		MvcTestResult withTheSimilarNames = delete(variable);

		GlobalVariableRequests.assertInUse(withTheExactName, Map.of(), Map.of(exact, "Desk Prod"), 0);
		assertThat(withTheSimilarNames).as("the delete with only similar names").hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	void deleteNeitherNamesNorCountsTheConnectorOfAnotherTenantWhenItNamesTheVariable() {
		Made variable = makeVariable();
		String here = makeConnector("Desk Prod", Map.of("team", referenceTo(variable)));
		String there = makeConnector("Desk Test", Map.of("team", referenceTo(variable)));
		StoredConnectors.moveToAnotherTenant(mongo, there);

		MvcTestResult withBoth = delete(variable);
		deleteConnector(here);
		MvcTestResult withTheOther = delete(variable);

		GlobalVariableRequests.assertInUse(withBoth, Map.of(), Map.of(here, "Desk Prod"), 0);
		assertThat(withTheOther).as("the delete without a connector of the tenant").hasStatus(HttpStatus.NO_CONTENT);
	}

	private String bodyOf(BreakingChange change, Made variable, String newValue) {
		String value = "\"value\": \"" + newValue + "\"";
		return switch (change) {
			case A_NEW_NAME -> "{ \"name\": \"" + GlobalVariableRequests.aName() + "\", " + value + " }";
			case OTHER_CAPITAL_LETTERS_IN_THE_NAME ->
				"{ \"name\": \"" + variable.name().toUpperCase(Locale.ROOT) + "\", " + value + " }";
			case SECRET -> "{ \"secret\": true, \"addresses\": [ \"https://desk.example.com\" ], " + value + " }";
			case A_WORKFLOW_LIMIT -> "{ \"workflows\": [ \"" + makeWorkflowWithoutAReference() + "\" ], " + value + " }";
		};
	}

	private String makeWorkflowWithoutAReference() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withRequestBody("Sync tickets", "\"No reference\"")));
	}

	private Made makeVariable() {
		return makeVariable(GlobalVariableRequests.aName());
	}

	private Made makeVariable(String name) {
		return new Made(name, GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"https://desk.example.com\"").toString())));
	}

	private String makeConnector(String name, Map<String, String> values) {
		return ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, name, values);
	}

	private void deleteConnector(String key) {
		assertThat(ConnectorRequests.delete(mvc, owner.sessionJwt(), key)).as("the delete of the connector")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	private MvcTestResult delete(Made variable) {
		return GlobalVariableRequests.delete(mvc, owner.sessionJwt(), variable.key());
	}

	private MvcTestResult change(Made variable, String ifMatch, String body) {
		return GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), ifMatch, body);
	}

	private static String referenceTo(Made variable) {
		return "{#global." + variable.name() + "}";
	}

	private record Made(String name, String key) {

	}

}
