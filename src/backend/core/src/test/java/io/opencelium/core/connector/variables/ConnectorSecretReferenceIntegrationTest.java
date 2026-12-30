package io.opencelium.core.connector.variables;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests.SecretVariable;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorSecretReferenceIntegrationTest {

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static final String TOKEN = "/oauth/token";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSecretReferenceIntegrationTest.class, () -> dataDir);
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

	private final String secret = "Secret-" + UUID.randomUUID();

	private StoredGlobalVariables storage;

	private LoggedInUser variableOwner;

	private LoggedInUser owner;

	private SecretVariable variable;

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
	void aConnectorOwnerWithExecuteOnTheSecretOfAnotherOwner() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		external.server().stubFor(post(urlEqualTo(TOKEN)).willReturn(okJson("{\"access_token\": \"token-1\"}")));
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		variableOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		variable = GlobalVariableRequests.makeASecret(mvc, variableOwner, secret, external.url());
		shareTheVariable(owner, "execute");
		invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"public\"/>"));
	}

	@Test
	void connectorTestSendsTheSecretAndCoreKeepsAndShowsOnlyTheReferenceWhenAProtectedItemHasIt() {
		Set<String> secretsBefore = storage.secretIds();

		MvcTestResult make = make(Map.of("apiKey", variable.reference()));
		String connector = ConnectorRequests.keyOf(make);
		MvcTestResult test = test(owner, connector);
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);

		assertOk(test);
		assertThatOneRequestHasTheApiKey(secret);
		for (MvcTestResult response : List.of(make, test, read)) {
			assertThat(LoginRequests.bodyOf(response)).as("the response").doesNotContain(secret);
		}
		assertShowsTheApiKey(make, variable.reference());
		assertShowsTheApiKey(read, variable.reference());
		assertThat(StoredConnectors.textOf(mongo, connector, "apiKey")).as("the stored text")
			.isEqualTo(variable.reference());
		assertThat(StoredConnectors.globalVariablesOf(mongo, connector)).containsExactly(variable.name());
		assertThat(storage.secretIds()).as("the stored secrets").isEqualTo(secretsBefore);
	}

	/// The connector of the token desk has a connector session, and its token belongs to the old secret.
	@Test
	void connectorTestSendsTheNewSecretOfEachConnectorWhenTheVariableOwnerChangesTheSecret() {
		String statusDesk = makeWithTheReference();
		String tokenDesk = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Token Desk", InvokerChanges.upload(mvc, owner, "token-desk.xml",
						InvokerFiles.tokenDeskWithLifetime("{url}" + TOKEN, "3600")),
						Map.of("url", external.url(), "clientSecret", variable.reference()))
					.toString()));
		assertOk(test(owner, statusDesk));
		assertOk(test(owner, tokenDesk));
		external.server().verify(1, postRequestedFor(urlEqualTo(TOKEN)).withHeader("X-Client-Secret", equalTo(secret)));
		external.server().resetRequests();
		String newSecret = "Secret-" + UUID.randomUUID();

		GlobalVariableRequests.change(mvc, variableOwner, variable.key(), "{\"value\": \"" + newSecret + "\"}");

		assertOk(test(owner, statusDesk));
		assertThatOneRequestHasTheApiKey(newSecret);
		assertOk(test(owner, tokenDesk));
		external.server().verify(1,
				postRequestedFor(urlEqualTo(TOKEN)).withHeader("X-Client-Secret", equalTo(newSecret)));
	}

	@ParameterizedTest(name = "the new access level: {0}")
	@ValueSource(strings = { "none", "view" })
	void connectorTestSendsTheSecretToATesterOfOnlyTheConnectorUntilItsOwnerLosesExecute(String level) {
		LoggedInUser tester = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String connector = makeWithTheReference();
		ConnectorRequests.shareEach(mvc, mongo, owner, tester, "execute", connector);
		assertOk(test(tester, connector));
		assertThatOneRequestHasTheApiKey(secret);
		external.server().resetRequests();

		shareTheVariable(owner, level);
		MvcTestResult withoutExecute = test(tester, connector);
		StoredGlobalVariables.remove(mongo, variable.key());
		MvcTestResult deleted = test(tester, connector);

		LoginRequests.assertProblem(withoutExecute, HttpStatus.CONFLICT, NOT_USABLE);
		assertThat(detailOf(withoutExecute)).as("the message").contains("apiKey", variable.name())
			.isEqualTo(detailOf(deleted));
		LoginRequests.assertProblem(deleted, HttpStatus.CONFLICT, NOT_USABLE);
		assertThatNoRequestWentOut();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			team   | SECRET
			team   | Key SECRET
			apiKey | Bearer SECRET
			apiKey | SECRETSECRET
			apiKey | {#global.unknown}
			""")
	void makeAndChangeNameTheItemAndKeepNothingUntilTheSecretIsAloneInAProtectedItem(String item, String template) {
		String text = template.replace("SECRET", variable.reference());
		String name = "Desk " + UUID.randomUUID();
		String connector = makeWithThePlainKey("Key-" + UUID.randomUUID());
		String etag = etagOf(connector);
		Map<String, String> values = withTheUrl(Map.of("apiKey", "Key-" + UUID.randomUUID()));
		values.put(item, text);

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(name, invoker, values).toString());
		MvcTestResult change = changeValue(owner, connector, item, text);

		ConnectorRequests.assertRefusesOnlyTheItems(make, NOT_USABLE, item);
		assertThat(LoginRequests.bodyOf(ConnectorRequests.list(mvc, owner.sessionJwt()))).as("the connectors")
			.doesNotContain(name);
		ConnectorRequests.assertRefusesOnlyTheItems(change, NOT_USABLE, item);
		assertThat(etagOf(connector)).as("the revision number of the connector").isEqualTo(etag);
		assertThat(StoredConnectors.globalVariablesOf(mongo, connector)).isEmpty();
		assertThat(make(Map.of("apiKey", variable.reference()))).as("the make with only the reference")
			.hasStatus(HttpStatus.CREATED);
		assertThat(changeValue(owner, connector, "apiKey", variable.reference()))
			.as("the change with only the reference").hasStatusOk();
	}

	@Test
	void makeGivesTheErrorsOfAnUnknownGlobalVariableUntilTheSenderHasExecuteOnTheSecret() {
		shareTheVariable(owner, "view");

		MvcTestResult withoutExecute = make(Map.of("apiKey", variable.reference()));
		MvcTestResult unknown = make(Map.of("apiKey", "{#global." + GlobalVariableRequests.aName() + "}"));

		ConnectorRequests.assertRefusesOnlyTheItems(unknown, NOT_USABLE, "apiKey");
		assertThat(LoginRequests.bodyOf(withoutExecute)).isEqualTo(LoginRequests.bodyOf(unknown));
		shareTheVariable(owner, "execute");
		assertThat(make(Map.of("apiKey", variable.reference()))).as("the make with execute")
			.hasStatus(HttpStatus.CREATED);
	}

	@Test
	void changeValuesDeletesTheOldValueWhenAReferenceReplacesASecretOfTheConnectorAndTheOtherWayRound() {
		String oldKey = "Key-" + UUID.randomUUID();
		String newKey = "Key-" + UUID.randomUUID();
		String connector = makeWithThePlainKey(oldKey);
		String oldSecretId = StoredConnectors.secretIdOf(mongo, connector, "apiKey");

		MvcTestResult toTheReference = changeValue(owner, connector, "apiKey", variable.reference());

		assertThat(toTheReference).as("the change to the reference").hasStatusOk();
		assertShowsTheApiKey(toTheReference, variable.reference());
		assertThat(storage.secretIds()).as("the stored secrets").doesNotContain(oldSecretId);
		assertOk(test(owner, connector));
		assertThatOneRequestHasTheApiKey(secret);
		external.server().resetRequests();

		MvcTestResult toTheKey = changeValue(owner, connector, "apiKey", newKey);

		assertThat(toTheKey).as("the change to the key").hasStatusOk();
		assertShowsTheApiKey(toTheKey, "****");
		assertThat(storage.plaintextOf(StoredConnectors.secretIdOf(mongo, connector, "apiKey"))).isEqualTo(newKey);
		assertThat(StoredConnectors.globalVariablesOf(mongo, connector)).isEmpty();
		assertOk(test(owner, connector));
		assertThatOneRequestHasTheApiKey(newKey);
		assertThat(storage.plaintextOf(storage.secretIdOf(variable.key()))).as("the secret global variable")
			.isEqualTo(secret);
	}

	@Test
	void changeValuesNeedsTheReferenceAgainWhenAnEditorWithExecuteOnTheSecretChangesAnotherValue() {
		LoggedInUser editor = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String connector = makeWithTheReference();
		ConnectorRequests.shareEach(mvc, mongo, owner, editor, "edit", connector);
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), invoker,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "view")))
			.as("the share of the invoker").hasStatusOk();
		assertShowsTheApiKey(ConnectorRequests.read(mvc, editor.sessionJwt(), connector), variable.reference());
		String withTheReference = """
				{ "values": { "team": "red", "apiKey": "%s" } }
				""".formatted(variable.reference());

		ConnectorRequests.assertRefusesOnlyTheItems(
				ConnectorRequests.changeValues(mvc, editor, connector, withTheReference), NOT_USABLE, "apiKey");

		shareTheVariable(editor, "execute");
		ConnectorRequests.assertRefusesOnlyTheItems(changeValue(editor, connector, "team", "red"), "kept-credential",
				"apiKey");
		assertThat(ConnectorRequests.changeValues(mvc, editor, connector, withTheReference))
			.as("the change with the reference").hasStatusOk();
		assertOk(test(editor, connector));
		assertThatOneRequestHasTheApiKey(secret);
	}

	/// Core puts in each value 1 time. The second connector has such a text in the secret storage, as a version of core
	/// without references wrote it.
	@Test
	void connectorTestSendsTheSecretAsItIsWhenItLooksLikeAReferenceOrAPlaceholder() {
		String confusing = "{#global." + variable.name() + "} {url} {apiKey}";
		SecretVariable looksLikeAReference = GlobalVariableRequests.makeASecret(mvc, owner, confusing, external.url());
		String withTheReference = ConnectorRequests
			.keyOf(make(Map.of("apiKey", looksLikeAReference.reference())));
		String withAStoredSecret = makeWithThePlainKey("Key-" + UUID.randomUUID());
		String secretId = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.store(TenantId.SELF_HOST, variable.reference().getBytes(StandardCharsets.UTF_8)))
			.id();
		mongo.getCollection("connectors")
			.updateOne(new Document("_id", withAStoredSecret).append("values.item", "apiKey"),
					new Document("$set", new Document("values.$.secretId", secretId)));

		assertOk(test(owner, withTheReference));
		assertThatOneRequestHasTheApiKey(confusing);
		external.server().resetRequests();
		assertOk(test(owner, withAStoredSecret));
		assertThatOneRequestHasTheApiKey(variable.reference());
	}

	private void shareTheVariable(LoggedInUser user, String level) {
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, user, level, variable.key());
	}

	private String makeWithTheReference() {
		return ConnectorRequests.keyOf(make(Map.of("apiKey", variable.reference())));
	}

	private String makeWithThePlainKey(String key) {
		return ConnectorRequests.keyOf(make(Map.of("apiKey", key)));
	}

	private MvcTestResult make(Map<String, String> values) {
		return ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk " + UUID.randomUUID(), invoker, withTheUrl(values)).toString());
	}

	private static Map<String, String> withTheUrl(Map<String, String> values) {
		Map<String, String> all = new HashMap<>(values);
		all.put("url", external.url());
		return all;
	}

	private MvcTestResult changeValue(LoggedInUser sender, String connector, String item, String text) {
		return ConnectorRequests.changeValues(mvc, sender, connector, """
				{ "values": { "%s": "%s" } }
				""".formatted(item, text));
	}

	private MvcTestResult test(LoggedInUser sender, String connector) {
		return ConnectorRequests.test(mvc, sender.sessionJwt(), connector);
	}

	private String etagOf(String connector) {
		return ConnectorRequests.etagOf(ConnectorRequests.read(mvc, owner.sessionJwt(), connector));
	}

	private static void assertShowsTheApiKey(MvcTestResult response, String shown) {
		assertThat(response).bodyJson().extractingPath("$.values.apiKey").isEqualTo(shown);
	}

	private static void assertOk(MvcTestResult test) {
		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
	}

	private static void assertThatOneRequestHasTheApiKey(String apiKey) {
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader("X-Api-Key", equalTo(apiKey)));
	}

	private static void assertThatNoRequestWentOut() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	private static String detailOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.detail");
	}

}
