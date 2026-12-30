package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import org.bson.Document;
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
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class AcceptAddressesFailureIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String CONNECTORS = "connectors";

	private static final String ONE_CONNECTOR_WITH_THE_ADDRESS = "one-connector-with-the-address";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AcceptAddressesFailureIntegrationTest.class, () -> dataDir);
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

	private LoggedInUser owner;

	private String variable;

	private Map<String, String> namesByConnector;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void twoConnectorsWithTheGlobalVariable() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"" + external.url() + "\"").toString()));
		String invoker = InvokerChanges.upload(mvc, owner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, ""));
		namesByConnector = Map.of(makeConnector(invoker, "Desk Prod"), "Desk Prod",
				makeConnector(invoker, "Desk Test"), "Desk Test");
	}

	/// A unique index, because no test knows which connector is the second one.
	@Test
	void changeLeavesTheSecondConnectorWaitingUntilItsOwnerAcceptsWhenTheDatabaseRefusesItsUpdate() {
		mongo.getCollection(CONNECTORS)
			.createIndex(Indexes.ascending("addresses"),
					new IndexOptions().name(ONE_CONNECTOR_WITH_THE_ADDRESS)
						.unique(true)
						.partialFilterExpression(new Document("addresses", external.localhostUrl())));

		MvcTestResult change = GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable, FIRST_ETAG,
				GlobalVariableRequests.acceptingChange(external.localhostUrl()));

		LoginRequests.assertProblem(change, HttpStatus.INTERNAL_SERVER_ERROR, "change-failed");
		assertThat(GlobalVariableRequests.valueOf(GlobalVariableRequests.read(mvc, owner.sessionJwt(), variable))
			.asString()).as("the stored value").isEqualTo(external.localhostUrl());
		Set<String> connectors = namesByConnector.keySet();
		assertThat(connectors).as("the connectors with the new address").filteredOn(this::hasTheNewAddress).hasSize(1);
		String accepted = connectors.stream().filter(this::hasTheNewAddress).findFirst().orElseThrow();
		String waiting = connectors.stream().filter(key -> !key.equals(accepted)).findFirst().orElseThrow();
		assertThatTheTestSendsTheRequest(accepted);
		assertThatTheTestSendsNoRequest(waiting);

		mongo.getCollection(CONNECTORS).dropIndex(ONE_CONNECTOR_WITH_THE_ADDRESS);
		MvcTestResult withTheSameValue = GlobalVariableRequests.changeTextAndAcceptAddresses(mvc, owner.sessionJwt(),
				variable, external.localhostUrl());
		GlobalVariableRequests.assertWaiting(withTheSameValue, Map.of(waiting, namesByConnector.get(waiting)), 0);
		assertThatTheTestSendsNoRequest(waiting);

		assertThat(ConnectorRequests.changeValues(mvc, owner, waiting, "{\"acceptAddresses\": true}"))
			.as("the acceptance of the owner").hasStatusOk();
		assertThatTheTestSendsTheRequest(waiting);
	}

	private boolean hasTheNewAddress(String connector) {
		return StoredConnectors.addressesOf(mongo, connector).contains(external.localhostUrl());
	}

	private void assertThatTheTestSendsNoRequest(String connector) {
		external.server().resetRequests();
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(external.url());

		LoginRequests.assertProblem(ConnectorRequests.test(mvc, owner.sessionJwt(), connector), HttpStatus.CONFLICT,
				"new-address");

		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	private void assertThatTheTestSendsTheRequest(String connector) {
		external.server().resetRequests();

		MvcTestResult test = ConnectorRequests.test(mvc, owner.sessionJwt(), connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader("Host",
				equalTo(external.localhostUrl().replace("http://", ""))));
	}

	private String makeConnector(String invoker, String connectorName) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body(connectorName, invoker,
						Map.of("url", "{#global." + name + "}", "apiKey", "Key-" + UUID.randomUUID()))
					.toString()));
	}

}
