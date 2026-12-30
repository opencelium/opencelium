package io.opencelium.core.connector.variables;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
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
class ConnectorReferenceChangeIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String PLAIN_URL = "https://old.example.com";

	private static final String PLAIN_ADDRESS = "https://old.example.com:443";

	private static final String DESK_ADDRESS = "https://desk.example.com:443";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorReferenceChangeIntegrationTest.class, () -> dataDir);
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

	private String invoker;

	@BeforeEach
	void aMemberWithAnInvoker() {
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
	}

	@Test
	void changeValuesKeepsTheNewTextAroundTheReferenceWhenTheItemHasAReference() {
		String reference = "{#global." + aGlobalVariable("\"https://desk.example.com\"") + "}";
		String key = make(reference + "/api");

		MvcTestResult change = change(key, FIRST_ETAG, body("url", reference + "/api/v2"));

		assertThat(change).as("the change").hasStatusOk();
		MvcTestResult read = read(key);
		assertThat(read).bodyJson().extractingPath("$.values.url").isEqualTo(reference + "/api/v2");
		assertThat(ConnectorRequests.addressesOf(read)).containsExactly(DESK_ADDRESS);
	}

	@Test
	void changeValuesAcceptsTheAddressOfTheValueOnlyWithAcceptAddressesWhenAReferenceReplacesAText() {
		String url = "{#global." + aGlobalVariable("\"https://desk.example.com\"") + "}/api";
		String key = make(PLAIN_URL);

		MvcTestResult change = change(key, FIRST_ETAG, body("url", url));
		assertThat(change).as("the change without acceptAddresses").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.values.url").isEqualTo(url);
		assertThat(ConnectorRequests.addressesOf(change)).containsExactly(PLAIN_ADDRESS);

		MvcTestResult acceptance = change(key, SECOND_ETAG, acceptance(body()));
		assertThat(acceptance).as("the change with acceptAddresses").hasStatusOk();
		assertThat(acceptance).bodyJson().extractingPath("$.values.url").isEqualTo(url);
		assertThat(ConnectorRequests.addressesOf(acceptance)).containsExactly(DESK_ADDRESS);
		assertThat(ConnectorRequests.addressesOf(read(key))).containsExactly(DESK_ADDRESS);
	}

	@Test
	void changeValuesStoresTheNamesOfTheConnectorAfterTheChangeWhenTheReferencesChange() {
		String first = aGlobalVariable("\"https://desk.example.com\"");
		String second = aGlobalVariable("\"blue\"");
		String key = make("{#global." + first + "}");

		assertThat(change(key, FIRST_ETAG, body("team", "{#global." + second + "}"))).hasStatusOk();
		assertThat(StoredConnectors.globalVariablesOf(mongo, key)).as("with 2 references")
			.containsExactlyInAnyOrder(first, second);

		assertThat(change(key, SECOND_ETAG, body("url", PLAIN_URL))).hasStatusOk();
		assertThat(StoredConnectors.globalVariablesOf(mongo, key)).as("with the second reference")
			.containsExactly(second);

		assertThat(change(key, "\"3\"", body("team", null))).hasStatusOk();
		assertThat(StoredConnectors.globalVariablesOf(mongo, key)).as("without a reference").isEmpty();
	}

	@Test
	void changeValuesStoresTheNamesWhenTheConnectorDocumentHasNoFieldForThem() {
		String first = aGlobalVariable("\"https://desk.example.com\"");
		String second = aGlobalVariable("\"blue\"");
		String key = make("{#global." + first + "}");
		StoredConnectors.removeTheFieldForTheGlobalVariables(mongo, key);

		assertThat(read(key)).bodyJson().extractingPath("$.values.url").isEqualTo("{#global." + first + "}");
		assertThat(change(key, FIRST_ETAG, body("team", "{#global." + second + "}"))).as("the change").hasStatusOk();
		assertThat(StoredConnectors.globalVariablesOf(mongo, key)).as("the stored names")
			.containsExactlyInAnyOrder(first, second);
	}

	@ParameterizedTest
	@EnumSource(BrokenReference.class)
	void changeValuesGivesStatus400AndNamesTheItemAndKeepsNothingWhenAReferenceBreaksARule(BrokenReference broken) {
		String key = make(PLAIN_URL);
		ObjectNode body = body(broken.item(), broken.makeTextFor(mvc, owner));
		((ObjectNode) body.get("values")).put("$secret", secretValue());

		assertThatTheChangeIsRefused(key, body, broken.problem(), broken.item());
	}

	@Test
	void changeValuesNamesEachItemWhenAlsoAnotherRuleIsBroken() {
		String key = make(PLAIN_URL);
		ObjectNode body = body("url", "{#global." + GlobalVariableRequests.aName() + "}");
		((ObjectNode) body.get("values")).put("team", 42);

		MvcTestResult change = change(key, FIRST_ETAG, body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-connector");
		assertThat(ConnectorRequests.problemsByItemOf(change))
			.isEqualTo(Map.of("team", "not-text", "url", "global-variable-not-usable"));
	}

	@Test
	void changeValuesGivesStatus400AndNamesTheItemWhenTheGlobalVariableOfAKeptReferenceIsGone() {
		String name = GlobalVariableRequests.aName();
		String variableKey = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"https://desk.example.com\"").toString()));
		String key = make("{#global." + name + "}/api");
		StoredGlobalVariables.remove(mongo, variableKey);

		assertThatTheChangeIsRefused(key, body("team", "blue"), "global-variable-not-usable", "url");
	}

	@ParameterizedTest(name = "a global variable that the sender can use: {0}")
	@ValueSource(booleans = { true, false })
	void changeValuesGivesStatus400AndNamesTheItemWhenTheBodyRemovesAValueAndTheDefaultValueHasAReference(
			boolean usable) {
		String name = usable ? aGlobalVariable("\"https://desk.example.com\"") : GlobalVariableRequests.aName();
		String key = make(PLAIN_URL);
		replaceInTheInvoker(">" + InvokerFiles.DESK_URL + "</item>", ">\\{#global." + name + "}/api</item>");

		assertThatTheChangeIsRefused(key, acceptance(body("url", null)), "unconfirmed-reference", "url");
	}

	@Test
	void changeValuesGivesStatus400AndNamesTheItemWhenTheInvokerHasANewItemWithAReferenceAsItsDefaultValue() {
		String reference = "{#global." + aGlobalVariable("\"blue\"") + "}";
		String key = make(PLAIN_URL);
		String urlItem = "<item name=\"url\" access=\"public\" required=\"true\">";
		replaceInTheInvoker(urlItem, "<item name=\"region\" access=\"public\">\\" + reference + "</item>" + urlItem);

		assertThatTheChangeIsRefused(key, body("team", "blue"), "unconfirmed-reference", "region");

		MvcTestResult change = change(key, FIRST_ETAG, body("region", reference));
		assertThat(change).as("the change with the item").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.values.region").isEqualTo(reference);
	}

	/// Core moves the text of the item into the secret storage at this change, and a secret must hold no reference.
	@Test
	void changeValuesGivesStatus400AndNamesTheItemWhenTheInvokerProtectsTheItemOfAKeptReference() {
		String key = make("{#global." + aGlobalVariable("\"https://desk.example.com\"") + "}/api");
		replaceInTheInvoker(
				"<item name=\"url\" access=\"public\" required=\"true\">" + InvokerFiles.DESK_URL + "</item>",
				"<item name=\"url\" access=\"protected\" required=\"true\"/>");

		assertThatTheChangeIsRefused(key, body("team", "blue"), "global-variable-not-usable", "url");
	}

	private void assertThatTheChangeIsRefused(String key, ObjectNode body, String problem, String item) {
		StoredGlobalVariables stored = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		Document connectorBefore = StoredConnectors.connector(mongo, key);
		Set<String> secretsBefore = stored.secretIds();

		MvcTestResult change = change(key, FIRST_ETAG, body);

		ConnectorRequests.assertRefusesOnlyTheItems(change, problem, item);
		assertThat(StoredConnectors.connector(mongo, key)).as("the stored connector").isEqualTo(connectorBefore);
		assertThat(stored.secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	private String aGlobalVariable(String valueJson) {
		return GlobalVariableRequests.makeWithANewName(mvc, owner, valueJson);
	}

	private String make(String url) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invoker, Map.of("url", url, "apiKey", secretValue())).toString()));
	}

	private MvcTestResult change(String key, String etag, ObjectNode body) {
		return ConnectorRequests.changeValues(mvc, owner.sessionJwt(), key, etag, body.toString());
	}

	private MvcTestResult read(String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		return read;
	}

	private void replaceInTheInvoker(String part, String newPart) {
		String file = InvokerFiles.connectorExample();
		String changed = file.replace(part, newPart);
		assertThat(changed).as("the changed invoker file").isNotEqualTo(file);
		MvcTestResult upload = InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile("connector-desk.xml", changed));
		assertThat(InvokerRequests.keysOf(upload)).as("the replaced invoker").containsExactly(invoker);
	}

	private static ObjectNode body() {
		ObjectNode body = JSON.createObjectNode();
		body.putObject("values");
		return body;
	}

	private static ObjectNode body(String item, @Nullable String text) {
		ObjectNode body = body();
		((ObjectNode) body.get("values")).put(item, text);
		return body;
	}

	private static ObjectNode acceptance(ObjectNode body) {
		return body.put("acceptAddresses", true);
	}

	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

}
