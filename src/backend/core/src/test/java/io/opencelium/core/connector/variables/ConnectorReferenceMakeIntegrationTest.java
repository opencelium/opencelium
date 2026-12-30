package io.opencelium.core.connector.variables;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexField;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerChanges;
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
class ConnectorReferenceMakeIntegrationTest {

	private static final String CONNECTORS = "connectors";

	private static final String DESK_ADDRESS = "https://desk.example.com:443";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorReferenceMakeIntegrationTest.class, () -> dataDir);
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

	@BeforeEach
	void aMember() {
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void makeShowsTheReferenceAndTheAddressOfItsValueWhenAPublicItemHasAReference() {
		String name = aGlobalVariable("\"https://desk.example.com/tenant-7\"");
		String url = "{#global." + name + "}/api";

		MvcTestResult make = make(Map.of("url", url));

		String key = ConnectorRequests.keyOf(make);
		for (MvcTestResult response : List.of(make, read(key))) {
			assertThat(response).bodyJson().extractingPath("$.values.url").isEqualTo(url);
			assertThat(ConnectorRequests.addressesOf(response)).containsExactly(DESK_ADDRESS);
			assertThat(LoginRequests.bodyOf(response)).as("the value of the global variable")
				.doesNotContain("tenant-7");
		}
	}

	@Test
	void makeStoresTheReferenceWithItsNameAndNoValueWhenAPublicItemHasAReference() {
		String host = aGlobalVariable("\"desk.example.com\"");
		String path = aGlobalVariable("\"tenant-7\"");
		String url = "https://{#global." + host + "}/{#global." + path + "}/{#global." + host + "}";

		String key = ConnectorRequests.keyOf(make(Map.of("url", url)));

		Document stored = StoredConnectors.connector(mongo, key);
		assertThat(stored.getList("values", Document.class))
			.anySatisfy(value -> assertThat(value).containsEntry("item", "url").containsEntry("text", url));
		assertThat(stored.toJson()).as("the value of the global variable").doesNotContain("tenant-7");
		assertThat(StoredConnectors.globalVariablesOf(mongo, key)).containsExactlyInAnyOrder(host, path);
	}

	@ParameterizedTest(name = "{0} in {1}")
	@CsvSource(delimiter = '|', textBlock = """
			"desk.example.com" | https://{#global.NAME}/api                  | https://desk.example.com:443
			8443               | https://desk.example.com:{#global.NAME}/api | https://desk.example.com:8443
			1e3                | https://desk.example.com:{#global.NAME}/api | https://desk.example.com:1000
			1.5                | https://v{#global.NAME}.example.com         | https://v1.5.example.com:443
			true               | https://{#global.NAME}.example.com          | https://true.example.com:443
			false              | https://{#global.NAME}.example.com          | https://false.example.com:443
			""")
	void makePutsTheTextOfTheValueIntoTheAddressWhenTheValueIsATextANumberOrATruthValue(String valueJson, String url,
			String address) {
		String text = url.replace("NAME", aGlobalVariable(valueJson));

		MvcTestResult read = read(ConnectorRequests.keyOf(make(Map.of("url", text))));

		assertThat(read).bodyJson().extractingPath("$.values.url").isEqualTo(text);
		assertThat(ConnectorRequests.addressesOf(read)).containsExactly(address);
	}

	@ParameterizedTest
	@EnumSource(BrokenReference.class)
	void makeGivesStatus400AndNamesTheItemAndKeepsNothingWhenAReferenceBreaksARule(BrokenReference broken) {
		String text = broken.makeTextFor(mvc, owner);
		Set<String> secretsBefore = stored().secretIds();

		MvcTestResult make = make(Map.of("$secret", secretValue(), broken.item(), text));

		ConnectorRequests.assertRefusesOnlyTheItems(make, broken.problem(), broken.item());
		assertThatNothingIsKept(secretsBefore);
	}

	@Test
	void makeAccepts100ReferencesAndRefuses101WhenTheReferencesAreIn2Items() {
		String reference = "{#global." + aGlobalVariable("\"https://desk.example.com\"") + "}";
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);

		MvcTestResult withOneTooMany = make(invoker, Map.of("url", reference, "team", reference.repeat(100)));
		assertThat(withOneTooMany).as("101 references").hasStatus(HttpStatus.BAD_REQUEST);
		String response = LoginRequests.bodyOf(withOneTooMany);
		assertThat(JsonPath.<List<String>>read(response, "$.errors[*].item")).isNotEmpty().isSubsetOf("url", "team");
		assertThat(JsonPath.<List<String>>read(response, "$.errors[*].problem")).containsOnly("too-many-references");

		MvcTestResult withTheMost = make(invoker, Map.of("url", reference, "team", reference.repeat(99)));
		assertThat(withTheMost).as("100 references").hasStatus(HttpStatus.CREATED);
		assertThat(ConnectorRequests.addressesOf(withTheMost)).containsExactly(DESK_ADDRESS);
	}

	@Test
	void makeNamesEachFieldAndEachItemWhenAlsoOtherRulesAreBroken() {
		ObjectNode body = ConnectorRequests.body("Desk Prod", ConnectorRequests.uploadTheConnectorDesk(mvc, owner),
				Map.of("apiKey", secretValue(), "url", "{#global." + GlobalVariableRequests.aName() + "}"));
		body.put("timeoutSeconds", 0);
		((ObjectNode) body.get("values")).put("team", 42);

		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-connector");
		String response = LoginRequests.bodyOf(make);
		assertThat(JsonPath.<List<String>>read(response, "$.errors[*].field")).containsExactly("timeoutSeconds");
		assertThat(ConnectorRequests.problemsByItemOf(make))
			.isEqualTo(Map.of("team", "not-text", "url", "global-variable-not-usable"));
	}

	/// An editor of the invoker chooses its default values and its hosts, so a default value alone must not use the
	/// access of the sender to a global variable.
	@ParameterizedTest(name = "a global variable that the sender can use: {0}")
	@ValueSource(booleans = { true, false })
	void makeGivesStatus400AndNamesTheItemAndKeepsNothingWhenOnlyTheDefaultValueHasAReference(boolean usable) {
		String name = usable ? aGlobalVariable("\"https://desk.example.com\"") : GlobalVariableRequests.aName();
		String invoker = uploadWithTheDefaultUrl("{#global." + name + "}/api");
		Set<String> secretsBefore = stored().secretIds();

		MvcTestResult make = make(invoker, Map.of());

		ConnectorRequests.assertRefusesOnlyTheItems(make, "unconfirmed-reference", "url");
		assertThatNothingIsKept(secretsBefore);
	}

	@Test
	void makeKeepsTheReferenceWhenTheBodyGivesTheTextOfTheDefaultValue() {
		String url = "{#global." + aGlobalVariable("\"https://desk.example.com\"") + "}/api";
		String invoker = uploadWithTheDefaultUrl(url);

		MvcTestResult read = read(ConnectorRequests.keyOf(make(invoker, Map.of("url", url))));

		assertThat(read).bodyJson().extractingPath("$.values.url").isEqualTo(url);
		assertThat(ConnectorRequests.addressesOf(read)).containsExactly(DESK_ADDRESS);
	}

	/// The test finds the index by its fields, so the name and the direction of the index are free.
	@Test
	void startupCreatesAnIndexThatIsNotUniqueOnTheTenantAndTheNamesOfTheGlobalVariables() {
		assertThat(mongo.indexOps(CONNECTORS).getIndexInfo())
			.filteredOn(index -> index.getIndexFields().stream().map(IndexField::getKey).toList()
				.equals(List.of("tenantId", "globalVariables")))
			.singleElement()
			.satisfies(index -> assertThat(index.isUnique()).as("unique").isFalse());
	}

	private String aGlobalVariable(String valueJson) {
		return GlobalVariableRequests.makeWithANewName(mvc, owner, valueJson);
	}

	private MvcTestResult make(Map<String, String> values) {
		return make(ConnectorRequests.uploadTheConnectorDesk(mvc, owner), values);
	}

	private MvcTestResult make(String invoker, Map<String, String> values) {
		ObjectNode body = ConnectorRequests.body("Desk Prod", invoker, Map.of("apiKey", secretValue()));
		values.forEach(((ObjectNode) body.get("values"))::put);
		return ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());
	}

	private MvcTestResult read(String key) {
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), key);
		assertThat(read).as("the read of the connector").hasStatusOk();
		return read;
	}

	/// In an invoker file, a backslash before the brace makes the reference a plain text of the default value.
	private String uploadWithTheDefaultUrl(String defaultUrl) {
		String file = InvokerFiles.connectorExample();
		String changed = file.replace(">" + InvokerFiles.DESK_URL + "</item>", ">\\" + defaultUrl + "</item>");
		assertThat(changed).as("the changed invoker file").isNotEqualTo(file);
		return InvokerChanges.upload(mvc, owner, "connector-desk.xml", changed);
	}

	private void assertThatNothingIsKept(Set<String> secretsBefore) {
		assertThat(mongo.getCollection(CONNECTORS).countDocuments(new Document("owner", owner.userId())))
			.as("the number of the connectors of the owner").isZero();
		assertThat(stored().secretIds()).as("the secrets of the tenant").isEqualTo(secretsBefore);
	}

	private StoredGlobalVariables stored() {
		return new StoredGlobalVariables(mongo, tenantRunner, secrets);
	}

	private static String secretValue() {
		return "Key-" + UUID.randomUUID();
	}

}
