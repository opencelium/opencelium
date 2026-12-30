package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static org.assertj.core.api.Assertions.assertThat;

/// An attacker writes the host of an own server next to the changed global variable, so that the old value still gives
/// the accepted address. For example, an old value that ends with `/` makes this text a part of the path. The new value
/// has no `/`, and the text is then the host of the request.
@MongoIntegrationTest
@AutoConfigureMockMvc
class AcceptAddressesHiddenHostIntegrationTest {

	private static final String FILE_NAME = "desk.xml";

	private static final String URL = "http://{host}/status";

	private static final String OLD_DESK = "http://old.example.com:80";

	private static FakeExternalSystem external;

	private static FakeExternalSystem serverOfTheAttacker;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AcceptAddressesHiddenHostIntegrationTest.class, () -> dataDir);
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

	private final String reference = "{#global." + name + "}";

	private final String desk = GlobalVariableRequests.aName();

	private final String deskReference = "{#global." + desk + "}";

	private LoggedInUser owner;

	private LoggedInUser attacker;

	private String variable;

	@BeforeAll
	static void startTheServers() {
		external = new FakeExternalSystem();
		serverOfTheAttacker = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheServers() {
		external.close();
		serverOfTheAttacker.close();
	}

	@BeforeEach
	void aGlobalVariableWhoseHostEndsWithASlash() {
		for (FakeExternalSystem system : new FakeExternalSystem[] { external, serverOfTheAttacker }) {
			system.server().resetAll();
			system.server().stubFor(any(anyUrl()).willReturn(ok()));
		}
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		attacker = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"" + hostOf(external.url()) + "/\"").toString()));
	}

	@Test
	void changeSendsNoCredentialToTheHostThatTheInvokerHasAfterTheValue() {
		String invoker = uploadAndShare(URL);
		String connector = makeConnector(invoker, reference);
		replaceTheInvoker(invoker, "http://{host}@" + hostOfTheAttacker() + "/status");

		assertThatTheAttackerGetsNothing(changeToTheNewHost(), connector);
	}

	@Test
	void changeSendsNoCredentialToTheHostThatAnotherGlobalVariableHasAfterTheValue() {
		String part = GlobalVariableRequests.aName();
		String variableOfTheAttacker = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc,
				attacker.sessionJwt(), GlobalVariableRequests.body(part, "\"tenant-7\"").toString()));
		GlobalVariableRequests.shareWith(mvc, mongo, attacker, owner, "execute", variableOfTheAttacker);
		String connector = makeConnector(uploadAndShare(URL), reference + "{#global." + part + "}");
		assertThat(GlobalVariableRequests.changeText(mvc, attacker.sessionJwt(), variableOfTheAttacker,
				"@" + hostOfTheAttacker()))
			.as("the change of the attacker, which gives no new address").hasStatusOk();

		assertThatTheAttackerGetsNothing(changeToTheNewHost(), connector);
	}

	/// `new.example.de.com` is a host that another person can have.
	@Test
	void changeAcceptsNoAddressWhenAnotherGlobalVariableGivesTheEndOfTheHost() {
		String end = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(end, "\".com\"").toString()));
		String deskVariable = makeTheDesk("old.example", owner);
		String connector = makeConnector(uploadAndShare(URL), deskReference + "{#global." + end + "}");

		assertThatTheConnectorKeepsItsAddress(changeTheDesk(deskVariable, owner, "new.example.de"), connector);
	}

	/// The owner accepted `.com` as an own text of the connector, so only the source of these characters is different.
	@Test
	void changeAcceptsNoAddressWhenAnotherGlobalVariableReplacedTheSameFixedTextOfTheHost() {
		String end = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(end, "\".com\"").toString()));
		String deskVariable = makeTheDesk("old.example", owner);
		String connector = makeConnector(uploadAndShare(URL), deskReference + ".com");
		assertThat(changeTheHost(owner, connector, deskReference + "{#global." + end + "}", false))
			.as("the reference in place of the same text").hasStatusOk();

		assertThatTheConnectorKeepsItsAddress(changeTheDesk(deskVariable, owner, "new.example.de"), connector);
	}

	/// The owner sees no address of the second URL, because its host has a private item. Later the item is public.
	@Test
	void changeAcceptsNoAddressOfAUrlThatHadNoAddressWhenTheConnectorAcceptedIt() {
		String deskVariable = makeTheDesk("old.example.com", owner);
		GlobalVariableRequests.shareWith(mvc, mongo, owner, attacker, "edit", deskVariable);
		String hidden = "http://{host}{more}ample.com";
		String invoker = uploadAndShareFile(tokenDesk("http://{host}", hidden,
				"<item name=\"more\" access=\"private\">{clientSecret}</item>"));
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invoker,
						Map.of("host", deskReference, "clientSecret", "Key-" + UUID.randomUUID()))
					.toString()));
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the addresses that the owner sees")
			.containsExactly(OLD_DESK);
		replaceTheFile(invoker, tokenDesk(hidden, hidden, "<item name=\"more\" access=\"public\"/>"));
		changeWithoutAcceptance(deskVariable, "old.ex");

		assertThatTheConnectorKeepsItsAddress(changeTheDesk(deskVariable, owner, "new.example.com"), connector);
	}

	/// Core puts a default value into the connector at each change of its values, also when the owner changes only the
	/// credential and accepts nothing.
	@Test
	void changeAcceptsNoAddressWhenADefaultValueOfTheInvokerCameIntoTheHostAfterTheAcceptance() {
		String deskVariable = makeTheDesk("old.example.com", owner);
		GlobalVariableRequests.shareWith(mvc, mongo, owner, attacker, "edit", deskVariable);
		String url = "http://{host}{more}/status";
		String invoker = uploadAndShareFile(statusDesk(url, "<item name=\"more\" access=\"public\"/>"));
		String connector = makeConnector(invoker, deskReference);
		replaceTheFile(invoker, statusDesk(url, "<item name=\"more\" access=\"public\">ample.com</item>"));
		changeWithoutAcceptance(deskVariable, "old.ex");
		assertThat(ConnectorRequests.changeValues(mvc, owner, connector,
				"{\"values\":{\"apiKey\":\"Key-" + UUID.randomUUID() + "\"}}"))
			.as("the new credential").hasStatusOk();

		assertThatTheConnectorKeepsItsAddress(changeTheDesk(deskVariable, owner, "new.example.com"), connector);
	}

	/// `new.example.comnew.example.com` is a host that another person can have.
	@Test
	void changeAcceptsNoAddressWhenTheInvokerHasTheValueASecondTimeDirectlyAfterIt() {
		String deskVariable = makeTheDesk("old.example.com/", owner);
		String connector = makeConnector(uploadAndShare("http://{host}{host}/status"), deskReference);

		assertThatTheConnectorKeepsItsAddress(changeTheDesk(deskVariable, owner, "new.example.com"), connector);
	}

	@Test
	void changeAcceptsTheNewAddressAgainWhenTheOwnerAcceptedTheChangedRequestInTheConnector() {
		String invoker = uploadAndShare(URL);
		String connector = makeConnector(invoker, reference);
		replaceTheInvoker(invoker, "http://{host}/v2/status");

		GlobalVariableRequests.assertWaiting(changeToTheNewHost(), Map.of(connector, "Desk Prod"), 0);
		acceptAsTheOwner(connector);

		GlobalVariableRequests.assertWaiting(changeToTheOldHost(), Map.of(), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(external.url());
	}

	@Test
	void changeAcceptsTheNewAddressOnlyAfterTheOwnerAcceptedItWhenTheConnectorHasNoFingerprint() {
		String connector = makeConnector(uploadAndShare(URL), reference);
		StoredConnectors.removeTheUrlFingerprints(mongo, connector);

		GlobalVariableRequests.assertWaiting(changeToTheNewHost(), Map.of(connector, "Desk Prod"), 0);
		acceptAsTheOwner(connector);

		GlobalVariableRequests.assertWaiting(changeToTheOldHost(), Map.of(), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(external.url());
	}

	/// The owner accepted this host as an own text, not as a place of the global variable.
	@Test
	void changeAcceptsTheNewAddressOnlyAfterTheOwnerAcceptedItWhenTheOwnerReplacedThePlainHostWithTheReference() {
		String connector = makeConnector(uploadAndShare(URL), hostOf(external.url()));
		assertThat(changeTheHost(owner, connector, reference, false)).as("the reference in place of the host")
			.hasStatusOk();

		GlobalVariableRequests.assertWaiting(changeToTheNewHost(), Map.of(connector, "Desk Prod"), 0);
		acceptAsTheOwner(connector);

		GlobalVariableRequests.assertWaiting(changeToTheOldHost(), Map.of(), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(external.url());
	}

	@Test
	void changeAcceptsNoAddressOfAChangedRequestWhenOnlyAChangeWithoutAcceptAddressesCameAfterIt() {
		String invoker = uploadAndShare(URL);
		String connector = makeConnector(invoker, reference);
		replaceTheInvoker(invoker, "http://{host}/v2/status");
		assertThat(changeTheHost(owner, connector, reference + "/tenant-7", false)).as("the change of the path")
			.hasStatusOk();

		GlobalVariableRequests.assertWaiting(changeToTheNewHost(), Map.of(connector, "Desk Prod"), 0);
	}

	@Test
	void changeAcceptsNoAddressOfAChangedRequestThatAnotherUserAcceptedWithoutTheCredentials() {
		String invoker = uploadAndShare(URL);
		String connector = makeConnector(invoker, reference);
		GlobalVariableRequests.shareWith(mvc, mongo, owner, attacker, "execute", variable);
		shareTheConnector(connector);
		replaceTheInvoker(invoker, "http://{host}/v2/status");
		assertThat(changeTheHost(attacker, connector, reference, true))
			.as("the acceptance of the attacker, which gives no new address").hasStatusOk();

		GlobalVariableRequests.assertWaiting(changeToTheNewHost(), Map.of(connector, "Desk Prod"), 0);
	}

	@Test
	void changeAcceptsTheNewAddressOfAChangedRequestThatAnotherUserAcceptedWithEachCredential() {
		String invoker = uploadAndShare(URL);
		String connector = makeConnector(invoker, reference);
		GlobalVariableRequests.shareWith(mvc, mongo, owner, attacker, "execute", variable);
		shareTheConnector(connector);
		replaceTheInvoker(invoker, "http://{host}/v2/status");
		assertThat(ConnectorRequests.changeValues(mvc, attacker, connector,
				"{\"values\":{\"apiKey\":\"Key-" + UUID.randomUUID() + "\"},\"acceptAddresses\":true}"))
			.as("the acceptance with the credential").hasStatusOk();

		GlobalVariableRequests.assertWaiting(changeToTheNewHost(), Map.of(), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(external.localhostUrl());
	}

	@Test
	void changeAcceptsTheNewAddressWhenAnotherGlobalVariableGivesOnlyThePath() {
		String part = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(part, "\"/tenant-7\"").toString()));
		String connector = makeConnector(uploadAndShare(URL), reference + "{#global." + part + "}");

		GlobalVariableRequests.assertWaiting(changeToTheNewHost(), Map.of(), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(external.localhostUrl());
	}

	private String makeTheDesk(String value, LoggedInUser user) {
		return GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, user.sessionJwt(),
				GlobalVariableRequests.body(desk, "\"" + value + "\"").toString()));
	}

	private MvcTestResult changeTheDesk(String deskVariable, LoggedInUser user, String value) {
		return GlobalVariableRequests.changeTextAndAcceptAddresses(mvc, user.sessionJwt(), deskVariable, value);
	}

	private void changeWithoutAcceptance(String deskVariable, String value) {
		assertThat(GlobalVariableRequests.changeText(mvc, attacker.sessionJwt(), deskVariable, value))
			.as("the change of the attacker, which gives no new address").hasStatusOk();
	}

	private void assertThatTheConnectorKeepsItsAddress(MvcTestResult change, String connector) {
		GlobalVariableRequests.assertWaiting(change, Map.of(connector, "Desk Prod"), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(OLD_DESK);
	}

	private MvcTestResult changeToTheNewHost() {
		return GlobalVariableRequests.changeTextAndAcceptAddresses(mvc, owner.sessionJwt(), variable,
				hostOf(external.localhostUrl()));
	}

	private MvcTestResult changeToTheOldHost() {
		return GlobalVariableRequests.changeTextAndAcceptAddresses(mvc, owner.sessionJwt(), variable,
				hostOf(external.url()));
	}

	private void assertThatTheAttackerGetsNothing(MvcTestResult change, String connector) {
		GlobalVariableRequests.assertWaiting(change, Map.of(connector, "Desk Prod"), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(external.url());
		MvcTestResult test = ConnectorRequests.test(mvc, owner.sessionJwt(), connector);
		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "new-address");
		assertThat(test).bodyJson().extractingPath("$.address").isEqualTo("http://" + hostOfTheAttacker());
		assertThat(serverOfTheAttacker.server().getAllServeEvents()).as("the requests to the server of the attacker")
			.isEmpty();
	}

	private void acceptAsTheOwner(String connector) {
		assertThat(changeTheHost(owner, connector, reference, true)).as("the acceptance of the owner").hasStatusOk();
	}

	private MvcTestResult changeTheHost(LoggedInUser sender, String connector, String host, boolean acceptAddresses) {
		return ConnectorRequests.changeValues(mvc, sender, connector,
				"{\"values\":{\"host\":\"" + host + "\"},\"acceptAddresses\":" + acceptAddresses + "}");
	}

	private String makeConnector(String invoker, String host) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invoker, Map.of("host", host, "apiKey", "Key-" + UUID.randomUUID()))
					.toString()));
	}

	private void shareTheConnector(String connector) {
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), connector,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, attacker), "edit")))
			.as("the share of the connector").hasStatusOk();
	}

	private String uploadAndShare(String url) {
		return uploadAndShareFile(statusDesk(url, ""));
	}

	private String uploadAndShareFile(String file) {
		String invoker = InvokerChanges.upload(mvc, attacker, FILE_NAME, file);
		assertThat(InvokerRequests.share(mvc, attacker.sessionJwt(), invoker,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, owner), "view")))
			.as("the share of the invoker").hasStatusOk();
		return invoker;
	}

	private void replaceTheInvoker(String invoker, String url) {
		replaceTheFile(invoker, statusDesk(url, ""));
	}

	private void replaceTheFile(String invoker, String file) {
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, attacker.sessionJwt(),
				InvokerRequests.xmlFile(FILE_NAME, file))))
			.as("the replaced invoker").containsExactly(invoker);
	}

	private static String statusDesk(String url, String moreItems) {
		return InvokerFiles.statusDesk(url, true, moreItems).replace("name=\"url\"", "name=\"host\"");
	}

	private static String tokenDesk(String address, String addressOfTheLogin, String moreItems) {
		return InvokerFiles.tokenDesk(addressOfTheLogin + "/oauth/token")
			.replace("name=\"url\"", "name=\"host\"")
			.replace("{url}", address)
			.replace("</config>", moreItems + "</config>");
	}

	private static String hostOfTheAttacker() {
		return hostOf(serverOfTheAttacker.localhostUrl());
	}

	private static String hostOf(String url) {
		return url.replace("http://", "");
	}

}
