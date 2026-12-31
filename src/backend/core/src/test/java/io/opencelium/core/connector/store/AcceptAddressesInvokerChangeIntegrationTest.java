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

/// The editor of a shared invoker sends a request to an own server on the same host. The global variable gives only the
/// host, so the new value also gives this request a new address, which the sender did not see.
@MongoIntegrationTest
@AutoConfigureMockMvc
class AcceptAddressesInvokerChangeIntegrationTest {

	private static final String FILE_NAME = "desk.xml";

	private static final String OLD_HOST = "127.0.0.1";

	private static final String NEW_HOST = "localhost";

	private static FakeExternalSystem external;

	private static FakeExternalSystem serverOfTheEditor;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AcceptAddressesInvokerChangeIntegrationTest.class, () -> dataDir);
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

	private LoggedInUser editor;

	private String variable;

	@BeforeAll
	static void startTheServers() {
		external = new FakeExternalSystem();
		serverOfTheEditor = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheServers() {
		external.close();
		serverOfTheEditor.close();
	}

	@BeforeEach
	void aGlobalVariableWithAHost() {
		for (FakeExternalSystem system : new FakeExternalSystem[] { external, serverOfTheEditor }) {
			system.server().resetAll();
			system.server().stubFor(any(anyUrl()).willReturn(ok()));
		}
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		editor = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"" + OLD_HOST + "\"").toString()));
	}

	@Test
	void changeAcceptsNoAddressAndTheConnectorTestSendsNothingWhenTheInvokerChangedTheOnlyRequest() {
		String invoker = uploadAndShare(statusDesk(external));
		String connector = makeConnector(invoker, "apiKey");
		replaceTheInvoker(invoker, statusDesk(serverOfTheEditor));

		MvcTestResult change = changeToTheNewHost();

		GlobalVariableRequests.assertWaiting(change, Map.of(connector, "Desk Prod"), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(addressOf(OLD_HOST, external));
		assertThatTheTestSendsNoRequestToTheEditor(connector);
	}

	@Test
	void changeAcceptsOnlyTheAddressOfTheOtherRequestsWhenTheInvokerChangedOneRequest() {
		String invoker = uploadAndShare(tokenDesk(external));
		String connector = makeConnector(invoker, "clientSecret");
		replaceTheInvoker(invoker, tokenDesk(serverOfTheEditor));

		MvcTestResult change = changeToTheNewHost();

		GlobalVariableRequests.assertWaiting(change, Map.of(connector, "Desk Prod"), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(addressOf(NEW_HOST, external));
		assertThatTheTestSendsNoRequestToTheEditor(connector);
	}

	private MvcTestResult changeToTheNewHost() {
		return GlobalVariableRequests.changeTextAndAcceptAddresses(mvc, owner.sessionJwt(), variable, NEW_HOST);
	}

	private void assertThatTheTestSendsNoRequestToTheEditor(String connector) {
		MvcTestResult test = ConnectorRequests.test(mvc, owner.sessionJwt(), connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "new-address");
		assertThat(test).bodyJson().extractingPath("$.address").isEqualTo(addressOf(NEW_HOST, serverOfTheEditor));
		assertThat(serverOfTheEditor.server().getAllServeEvents()).as("the requests to the server of the editor")
			.isEmpty();
	}

	private String makeConnector(String invoker, String credential) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invoker,
						Map.of("host", "{#global." + name + "}", credential, "Key-" + UUID.randomUUID()))
					.toString()));
	}

	private String uploadAndShare(String file) {
		String invoker = InvokerChanges.upload(mvc, editor, FILE_NAME, file);
		assertThat(InvokerRequests.share(mvc, editor.sessionJwt(), invoker,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, owner), "view")))
			.as("the share of the invoker").hasStatusOk();
		return invoker;
	}

	private void replaceTheInvoker(String invoker, String file) {
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, editor.sessionJwt(),
				InvokerRequests.xmlFile(FILE_NAME, file))))
			.as("the replaced invoker").containsExactly(invoker);
	}

	private static String statusDesk(FakeExternalSystem system) {
		return withTheItemHost(InvokerFiles.statusDesk(addressOf("{host}", system) + "/status", true, ""));
	}

	/// Only the step `login` goes to the given server.
	private static String tokenDesk(FakeExternalSystem system) {
		return withTheItemHost(InvokerFiles.tokenDesk(addressOf("{host}", system) + "/oauth/token"));
	}

	private static String withTheItemHost(String file) {
		return file.replace("name=\"url\"", "name=\"host\"").replace("{url}", addressOf("{host}", external));
	}

	private static String addressOf(String host, FakeExternalSystem system) {
		return "http://" + host + ":" + system.server().port();
	}

}
