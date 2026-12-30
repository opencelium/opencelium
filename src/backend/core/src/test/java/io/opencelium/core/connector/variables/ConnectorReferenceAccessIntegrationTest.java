package io.opencelium.core.connector.variables;

import java.nio.file.Path;
import java.util.List;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorReferenceAccessIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String DESK_URL_JSON = "\"https://desk.example.com\"";

	private static final String DESK_ADDRESS = "https://desk.example.com:443";

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private enum Unusable {

		WITHOUT_AN_ENTRY,

		WITH_VIEW,

		AN_OBJECT_WITH_VIEW,

		A_SECRET_WITH_VIEW,

		WITH_A_WORKFLOW_LIMIT_AND_VIEW,

		IN_ANOTHER_TENANT,

		WITH_OTHER_CAPITAL_LETTERS

	}

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorReferenceAccessIntegrationTest.class, () -> dataDir);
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

	private LoggedInUser variableOwner;

	private LoggedInUser sender;

	private String invoker;

	@BeforeEach
	void aSenderWithAnInvokerAndTheOwnerOfTheGlobalVariables() {
		variableOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, sender);
	}

	@ParameterizedTest
	@EnumSource(Unusable.class)
	void makeGivesTheResponseForAnUnknownNameWhenTheSenderHasNoExecuteOnTheGlobalVariable(Unusable state) {
		String name = aGlobalVariable(state);

		for (String item : List.of("url", "apiKey")) {
			String unknown = GlobalVariableRequests.aName();
			MvcTestResult forUnknown = make(Map.of(item, referenceTo(unknown)));
			MvcTestResult forUnusable = make(Map.of(item, referenceTo(name)));

			ConnectorRequests.assertRefusesOnlyTheItems(forUnknown, NOT_USABLE, item);
			assertSameResponse(forUnusable, name, forUnknown, unknown);
		}
	}

	@ParameterizedTest
	@EnumSource(Unusable.class)
	void changeValuesGivesTheResponseForAnUnknownNameWhenTheSenderHasNoExecuteOnTheGlobalVariable(Unusable state) {
		String name = aGlobalVariable(state);
		String unknown = GlobalVariableRequests.aName();
		String key = ConnectorRequests.keyOf(make(Map.of("url", "https://old.example.com")));

		MvcTestResult forUnknown = change(sender, key, bodyWith(Map.of("team", referenceTo(unknown))));
		MvcTestResult forUnusable = change(sender, key, bodyWith(Map.of("team", referenceTo(name))));

		ConnectorRequests.assertRefusesOnlyTheItems(forUnknown, NOT_USABLE, "team");
		assertSameResponse(forUnusable, name, forUnknown, unknown);
	}

	@ParameterizedTest
	@ValueSource(strings = { "execute", "admin" })
	void makeShowsTheAddressOfTheValueWhenAnEntryGivesTheSenderExecuteOrMore(String level) {
		Made variable = make(variableOwner, DESK_URL_JSON);
		share(variable, level);

		MvcTestResult make = make(Map.of("url", referenceTo(variable.name())));

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertThat(ConnectorRequests.addressesOf(make)).containsExactly(DESK_ADDRESS);
	}

	@Test
	void makeShowsTheAddressOfTheValueWhenTheSenderIsTheTenantAdminWithoutAnEntry() {
		Made variable = make(variableOwner, DESK_URL_JSON);
		sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, sender);

		MvcTestResult make = make(Map.of("url", referenceTo(variable.name())));

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertThat(ConnectorRequests.addressesOf(make)).containsExactly(DESK_ADDRESS);
	}

	@Test
	void readShowsTheReferenceAndTheAddressWhenTheReaderHasNoAccessToTheGlobalVariable() {
		Made variable = make(variableOwner, "\"https://desk.example.com/tenant-7\"");
		share(variable, "execute");
		String key = ConnectorRequests.keyOf(make(Map.of("url", referenceTo(variable.name()))));
		LoggedInUser reader = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ConnectorRequests.shareEach(mvc, mongo, sender, reader, "view", key);

		MvcTestResult read = ConnectorRequests.read(mvc, reader.sessionJwt(), key);

		assertThat(read).as("the read").hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.values.url").isEqualTo(referenceTo(variable.name()));
		assertThat(ConnectorRequests.addressesOf(read)).containsExactly(DESK_ADDRESS);
		assertThat(LoginRequests.bodyOf(read)).as("the value of the global variable").doesNotContain("tenant-7");
	}

	/// With another public value, such an editor could send the private value to a host of its own.
	@Test
	void changeValuesNamesTheItemOfTheKeptReferenceWhenAnEditorWithoutExecuteChangesAnotherItem() {
		Made variable = make(variableOwner, DESK_URL_JSON);
		share(variable, "execute");
		String key = ConnectorRequests.keyOf(make(Map.of("url", referenceTo(variable.name()))));
		LoggedInUser editor = anEditorOf(key);
		ObjectNode body = bodyWith(Map.of("team", "blue", "apiKey", secretValue()));

		assertThatTheChangeIsRefused(editor, key, body, "url");

		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, editor, "execute", variable.key());
		assertThat(change(editor, key, body)).as("the same change with execute").hasStatusOk();
	}

	/// Through its own proxy, such an editor could read the private value in the requests of the connector.
	@Test
	void changeValuesNamesTheItemOfTheKeptReferenceWhenAnEditorWithoutExecuteChangesOnlyTheProxy() {
		Made variable = make(variableOwner, DESK_URL_JSON);
		share(variable, "execute");
		String key = aConnectorWithoutACredential(referenceTo(variable.name()));
		LoggedInUser editor = anEditorOf(key);
		ObjectNode body = JSON.createObjectNode();
		body.set("proxy", ConnectorRequests.proxy("own", "http://proxy.example.com:3128", null, null));

		assertThatTheChangeIsRefused(editor, key, body, "url");

		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, editor, "execute", variable.key());
		assertThat(change(editor, key, body)).as("the same change with execute").hasStatusOk();
	}

	@Test
	void changeValuesNamesTheItemOfTheKeptReferenceUntilATextReplacesItWhenTheOwnerLostExecute() {
		Made variable = make(variableOwner, DESK_URL_JSON);
		share(variable, "execute");
		String key = ConnectorRequests.keyOf(make(Map.of("url", referenceTo(variable.name()))));
		share(variable, "view");

		assertThatTheChangeIsRefused(sender, key, bodyWith(Map.of("team", "blue")), "url");

		MvcTestResult change = change(sender, key,
				bodyWith(Map.of("team", "blue", "url", "https://old.example.com")));
		assertThat(change).as("the change that replaces the reference").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.values.url").isEqualTo("https://old.example.com");
	}

	private String aGlobalVariable(Unusable state) {
		String name = GlobalVariableRequests.aName();
		String body = switch (state) {
			case AN_OBJECT_WITH_VIEW -> GlobalVariableRequests.body(name, "{\"url\": \"x\"}").toString();
			case A_SECRET_WITH_VIEW ->
				GlobalVariableRequests.secretBody(name, secretValue(), "https://desk.example.com").toString();
			default -> GlobalVariableRequests.body(name, DESK_URL_JSON).toString();
		};
		boolean ofTheSender = state == Unusable.IN_ANOTHER_TENANT || state == Unusable.WITH_OTHER_CAPITAL_LETTERS;
		LoggedInUser owner = ofTheSender ? sender : variableOwner;
		String key = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(), body));
		StoredGlobalVariables stored = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		switch (state) {
			case WITH_VIEW, AN_OBJECT_WITH_VIEW, A_SECRET_WITH_VIEW -> share(new Made(key, name), "view");
			case WITH_A_WORKFLOW_LIMIT_AND_VIEW -> {
				share(new Made(key, name), "view");
				stored.setField(key, "workflows", List.of("workflow-1"));
			}
			case IN_ANOTHER_TENANT -> stored.setField(key, "tenantId", "another-tenant");
			case WITHOUT_AN_ENTRY, WITH_OTHER_CAPITAL_LETTERS -> {
			}
		}
		return state == Unusable.WITH_OTHER_CAPITAL_LETTERS ? name.toUpperCase(Locale.ROOT) : name;
	}

	private Made make(LoggedInUser owner, String valueJson) {
		String name = GlobalVariableRequests.aName();
		return new Made(GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, valueJson).toString())), name);
	}

	private void share(Made variable, String level) {
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, sender, level, variable.key());
	}

	private MvcTestResult make(Map<String, String> values) {
		ObjectNode body = ConnectorRequests.body("Desk Prod", invoker, Map.of("apiKey", secretValue()));
		values.forEach(((ObjectNode) body.get("values"))::put);
		return ConnectorRequests.make(mvc, sender.sessionJwt(), body.toString());
	}

	/// With a kept credential, the rule of that credential already refuses a new proxy.
	private String aConnectorWithoutACredential(String url) {
		String file = InvokerFiles.connectorExample();
		String changed = file.replace("<item name=\"apiKey\" access=\"protected\" required=\"true\"/>",
				"<item name=\"apiKey\" access=\"protected\"/>");
		assertThat(changed).as("the changed invoker file").isNotEqualTo(file);
		MvcTestResult upload = InvokerRequests.uploadWithReplace(mvc, sender.sessionJwt(),
				InvokerRequests.xmlFile("connector-desk.xml", changed));
		assertThat(InvokerRequests.keysOf(upload)).as("the replaced invoker").containsExactly(invoker);
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, sender.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invoker, Map.of("url", url)).toString()));
	}

	private static ObjectNode bodyWith(Map<String, String> values) {
		ObjectNode body = JSON.createObjectNode();
		values.forEach(body.putObject("values")::put);
		return body;
	}

	private MvcTestResult change(LoggedInUser user, String key, ObjectNode body) {
		return ConnectorRequests.changeValues(mvc, user.sessionJwt(), key, FIRST_ETAG, body.toString());
	}

	/// A change of the values also needs `view` on the invoker.
	private LoggedInUser anEditorOf(String key) {
		LoggedInUser editor = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		ConnectorRequests.shareEach(mvc, mongo, sender, editor, "edit", key);
		assertThat(InvokerRequests.share(mvc, sender.sessionJwt(), invoker,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "view")))
			.as("the share of the invoker").hasStatusOk();
		return editor;
	}

	private void assertThatTheChangeIsRefused(LoggedInUser user, String key, ObjectNode body, String item) {
		StoredGlobalVariables stored = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		Document connectorBefore = StoredConnectors.connector(mongo, key);
		Set<String> secretsBefore = stored.secretIds();

		ConnectorRequests.assertRefusesOnlyTheItems(change(user, key, body), NOT_USABLE, item);

		assertThat(StoredConnectors.connector(mongo, key)).as("the stored connector").isEqualTo(connectorBefore);
		assertThat(stored.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	private static void assertSameResponse(MvcTestResult response, String name, MvcTestResult expected,
			String expectedName) {
		assertThat(response).as("the response for the unusable name").hasStatus(expected.getResponse().getStatus());
		assertThat(response.getResponse().getContentType()).isEqualTo(expected.getResponse().getContentType());
		assertThat(LoginRequests.bodyOf(response).replace(name, "NAME"))
			.isEqualTo(LoginRequests.bodyOf(expected).replace(expectedName, "NAME"));
	}

	private static String referenceTo(String name) {
		return "{#global." + name + "}";
	}

	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

	private record Made(String key, String name) {

	}

}
