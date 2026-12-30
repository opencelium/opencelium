package io.opencelium.core.variables.edit;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests.SecretVariable;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class WaitingConnectorsIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String FIRST_URL = "https://desk-1.example.com";

	private static final String SECOND_URL = "https://desk-2.example.com";

	private static final String THIRD_URL = "https://desk-3.example.com";

	private static final String FIRST_ADDRESS = "https://desk-1.example.com:443";

	private static final String SECOND_ADDRESS = "https://desk-2.example.com:443";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WaitingConnectorsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final String name = GlobalVariableRequests.aName();

	private final Map<LoggedInUser, String> invokers = new HashMap<>();

	private LoggedInUser owner;

	private LoggedInUser ben;

	private LoggedInUser carl;

	private String variable;

	@BeforeEach
	void aGlobalVariableThatTwoOtherUsersCanUse() {
		owner = aMember();
		ben = aMember();
		carl = aMember();
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"" + FIRST_URL + "\"").toString()));
		share(ben, "execute");
		share(carl, "execute");
	}

	@Test
	void changeNamesTheWaitingConnectorsThatTheSenderCanReadAndCountsTheOthersWhenThreeOwnersUseTheVariable() {
		String first = makeConnector(owner, "Desk Prod");
		String second = makeConnector(owner, "Desk Test");
		String ofBen = makeConnector(ben, "Desk Of Ben");
		String ofCarl = makeConnector(carl, "Desk Of Carl");
		ConnectorRequests.shareEach(mvc, mongo, ben, owner, "view", ofBen);

		MvcTestResult accepting = changeAndAccept(owner, SECOND_URL);
		MvcTestResult withoutAcceptAddresses = change(owner, THIRD_URL);

		GlobalVariableRequests.assertWaiting(accepting, Map.of(ofBen, "Desk Of Ben"), 1);
		GlobalVariableRequests.assertWaiting(withoutAcceptAddresses,
				Map.of(first, "Desk Prod", second, "Desk Test", ofBen, "Desk Of Ben"), 1);
		for (MvcTestResult change : new MvcTestResult[] { accepting, withoutAcceptAddresses }) {
			assertThat(LoginRequests.bodyOf(change)).as("the response")
				.doesNotContain(ofCarl, "Desk Of Carl", ben.userId(), carl.userId(),
						LoginRequests.usernameOf(mongo, ben), LoginRequests.usernameOf(mongo, carl));
		}
		assertAcceptedAddresses(first, SECOND_ADDRESS);
		assertAcceptedAddresses(second, SECOND_ADDRESS);
		assertAcceptedAddresses(ofBen, FIRST_ADDRESS);
		assertAcceptedAddresses(ofCarl, FIRST_ADDRESS);
	}

	@ParameterizedTest(name = "acceptAddresses: {0}")
	@ValueSource(strings = { "false", "null" })
	void changeLeavesTheConnectorWaitingWhenAcceptAddressesIsNotTrue(String acceptAddresses) {
		String connector = makeConnector(owner, "Desk Prod");

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, FIRST_ETAG,
				"{\"value\": \"" + SECOND_URL + "\", \"acceptAddresses\": " + acceptAddresses + "}");

		GlobalVariableRequests.assertWaiting(change, Map.of(connector, "Desk Prod"), 0);
		assertAcceptedAddresses(connector, FIRST_ADDRESS);
	}

	@ParameterizedTest(name = "value: {0}")
	@ValueSource(strings = { "{\"host\": \"desk-2.example.com\"}", "null", "\"https://desk 2.example.com\"" })
	void changeLeavesNoConnectorWaitingAndKeepsTheAcceptedAddressWhenTheNewValueGivesNoAddress(String value) {
		String connector = makeConnector(owner, "Desk Prod");

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, FIRST_ETAG,
				"{\"value\": " + value + ", \"acceptAddresses\": true}");

		GlobalVariableRequests.assertWaiting(change, Map.of(), 0);
		assertAcceptedAddresses(connector, FIRST_ADDRESS);
	}

	@Test
	void changeLeavesTheConnectorWaitingWhenTheOldValueGaveNoAddress() {
		String connector = makeConnector(owner, "Desk Prod");
		GlobalVariableRequests.assertWaiting(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable,
				FIRST_ETAG, "{\"value\": null}"), Map.of(), 0);

		MvcTestResult change = changeAndAccept(owner, SECOND_URL);

		GlobalVariableRequests.assertWaiting(change, Map.of(connector, "Desk Prod"), 0);
		assertAcceptedAddresses(connector, FIRST_ADDRESS);
	}

	@Test
	void changeLeavesOnlyTheConnectorWaitingWhoseOwnerLostTheOtherGlobalVariableWhenItHasAcceptAddresses() {
		String otherName = GlobalVariableRequests.aName();
		String other = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, ben.sessionJwt(),
				GlobalVariableRequests.body(otherName, "\"Support\"").toString()));
		GlobalVariableRequests.shareWith(mvc, mongo, ben, owner, "execute", other);
		ObjectNode withBothVariables = bodyOf(owner, "Desk Test", aKey());
		((ObjectNode) withBothVariables.get("values")).put("team", "{#global." + otherName + "}");
		String accepted = makeConnector(owner, "Desk Prod");
		String waiting = makeConnector(owner, withBothVariables);
		GlobalVariableRequests.shareWith(mvc, mongo, ben, owner, "none", other);

		MvcTestResult change = changeAndAccept(owner, SECOND_URL);

		GlobalVariableRequests.assertWaiting(change, Map.of(waiting, "Desk Test"), 0);
		assertAcceptedAddresses(accepted, SECOND_ADDRESS);
		assertAcceptedAddresses(waiting, FIRST_ADDRESS);
	}

	@Test
	void changeLeavesEachConnectorWaitingWhenTheTenantAdminSendsAcceptAddresses() {
		String ofTheOwner = makeConnector(owner, "Desk Prod");
		String ofBen = makeConnector(ben, "Desk Of Ben");

		MvcTestResult change = GlobalVariableRequests.changeTextAndAcceptAddresses(mvc,
				LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), variable, SECOND_URL);

		GlobalVariableRequests.assertWaiting(change, Map.of(ofTheOwner, "Desk Prod", ofBen, "Desk Of Ben"), 0);
		assertAcceptedAddresses(ofTheOwner, FIRST_ADDRESS);
		assertAcceptedAddresses(ofBen, FIRST_ADDRESS);
	}

	@Test
	void changeAcceptsOnlyTheConnectorOfTheSenderWhenTheSenderIsNotTheOwnerOfTheVariable() {
		String ofTheOwner = makeConnector(owner, "Desk Prod");
		String ofBen = makeConnector(ben, "Desk Of Ben");
		share(ben, "edit");

		MvcTestResult change = changeAndAccept(ben, SECOND_URL);

		GlobalVariableRequests.assertWaiting(change, Map.of(), 1);
		assertAcceptedAddresses(ofTheOwner, FIRST_ADDRESS);
		assertAcceptedAddresses(ofBen, SECOND_ADDRESS);
	}

	@Test
	void changeLeavesTheConnectorWaitingUntilTheVariableHasAnAcceptedAddressAgainWhenItsOldAddressIsNotAccepted() {
		String connector = makeConnector(owner, "Desk Prod");
		Map<String, String> onlyTheConnector = Map.of(connector, "Desk Prod");

		GlobalVariableRequests.assertWaiting(change(owner, SECOND_URL), onlyTheConnector, 0);
		GlobalVariableRequests.assertWaiting(changeAndAccept(owner, THIRD_URL), onlyTheConnector, 0);
		assertAcceptedAddresses(connector, FIRST_ADDRESS);

		GlobalVariableRequests.assertWaiting(change(owner, FIRST_URL), Map.of(), 0);
		GlobalVariableRequests.assertWaiting(changeAndAccept(owner, SECOND_URL), Map.of(), 0);
		assertAcceptedAddresses(connector, SECOND_ADDRESS);
	}

	@Test
	void changeLeavesOnlyTheConnectorWaitingWhoseSecretDoesNotHaveTheNewAddressWhenItHasAcceptAddresses() {
		SecretVariable ofBothAddresses = makeASecret(FIRST_URL, SECOND_URL);
		SecretVariable ofTheOldAddress = makeASecret(FIRST_URL);
		String accepted = makeConnector(owner, bodyOf(owner, "Desk Prod", ofBothAddresses.reference()));
		String waiting = makeConnector(owner, bodyOf(owner, "Desk Test", ofTheOldAddress.reference()));

		MvcTestResult change = changeAndAccept(owner, SECOND_URL);

		GlobalVariableRequests.assertWaiting(change, Map.of(waiting, "Desk Test"), 0);
		assertAcceptedAddresses(accepted, SECOND_ADDRESS);
		assertAcceptedAddresses(waiting, FIRST_ADDRESS);
	}

	@Test
	void changeLeavesOnlyTheConnectorWithAnOwnProxyWaitingWhenTheNewAddressOfASecretHasTheSchemeHttp() {
		String httpUrl = "http://desk-1.example.com";
		SecretVariable secret = makeASecret(FIRST_URL, httpUrl);
		ObjectNode withAnOwnProxy = bodyOf(owner, "Desk Test", secret.reference());
		withAnOwnProxy.set("proxy", ConnectorRequests.proxy("own", "http://proxy.example.com:3128", null, null));
		String accepted = makeConnector(owner, bodyOf(owner, "Desk Prod", secret.reference()));
		String waiting = makeConnector(owner, withAnOwnProxy);

		MvcTestResult change = changeAndAccept(owner, httpUrl);

		GlobalVariableRequests.assertWaiting(change, Map.of(waiting, "Desk Test"), 0);
		assertAcceptedAddresses(accepted, "http://desk-1.example.com:80");
		assertAcceptedAddresses(waiting, FIRST_ADDRESS);
	}

	/// The move mark is on a connector that its owner got at the delete of another OpenCelium user.
	@Test
	void changeLeavesOnlyTheMovedConnectorWaitingWhenItsOwnerMustGiveAKeptCredentialAgain() {
		String accepted = makeConnector(owner, "Desk Prod");
		String moved = makeConnector(owner, "Desk Test");
		StoredConnectors.setField(mongo, moved, "moveMark", true);

		MvcTestResult change = changeAndAccept(owner, SECOND_URL);

		GlobalVariableRequests.assertWaiting(change, Map.of(moved, "Desk Test"), 0);
		assertAcceptedAddresses(accepted, SECOND_ADDRESS);
		assertAcceptedAddresses(moved, FIRST_ADDRESS);
	}

	@Test
	void changeHasTheFieldWaitingOnlyForANewValueWhenNoConnectorGetsANewAddress() {
		SecretVariable secret = makeASecret(FIRST_URL);
		makeConnector(owner, bodyOf(owner, "Desk Prod", secret.reference()));

		MvcTestResult newDescription = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, FIRST_ETAG,
				"{\"description\": \"The URL of the desk.\"}");
		MvcTestResult newPath = change(owner, FIRST_URL + "/tenant-7");
		MvcTestResult newSecret = GlobalVariableRequests.changeText(mvc, owner.sessionJwt(), secret.key(), aKey());

		assertThat(newDescription).as("the change of the description").hasStatusOk();
		assertThat(newDescription).bodyJson().doesNotHavePath("$.waiting");
		GlobalVariableRequests.assertWaiting(newPath, Map.of(), 0);
		GlobalVariableRequests.assertWaiting(newSecret, Map.of(), 0);
	}

	private MvcTestResult change(LoggedInUser sender, String url) {
		return GlobalVariableRequests.changeText(mvc, sender.sessionJwt(), variable, url);
	}

	private MvcTestResult changeAndAccept(LoggedInUser sender, String url) {
		return GlobalVariableRequests.changeTextAndAcceptAddresses(mvc, sender.sessionJwt(), variable, url);
	}

	private void assertAcceptedAddresses(String connector, String address) {
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(address);
	}

	private String makeConnector(LoggedInUser user, String connectorName) {
		return makeConnector(user, bodyOf(user, connectorName, aKey()));
	}

	private String makeConnector(LoggedInUser user, ObjectNode body) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, user.sessionJwt(), body.toString()));
	}

	private ObjectNode bodyOf(LoggedInUser user, String connectorName, String apiKey) {
		String invoker = invokers.computeIfAbsent(user, uploader -> InvokerChanges.upload(mvc, uploader,
				"status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"public\"/>")));
		return ConnectorRequests.body(connectorName, invoker,
				Map.of("url", "{#global." + name + "}", "apiKey", apiKey));
	}

	private SecretVariable makeASecret(String... addresses) {
		return GlobalVariableRequests.makeASecret(mvc, owner, aKey(), addresses);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private void share(LoggedInUser user, String level) {
		GlobalVariableRequests.shareWith(mvc, mongo, owner, user, level, variable);
	}

	private static String aKey() {
		return "Key-" + UUID.randomUUID();
	}

}
