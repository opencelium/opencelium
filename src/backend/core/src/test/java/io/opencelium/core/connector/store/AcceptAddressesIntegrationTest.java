package io.opencelium.core.connector.store;

import java.nio.file.Path;
import java.util.List;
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
import org.springframework.http.HttpHeaders;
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

/// The external system has 2 addresses, so the global variable can get a new address that answers.
@MongoIntegrationTest
@AutoConfigureMockMvc
class AcceptAddressesIntegrationTest {

	private static final String TOKEN = "/oauth/token";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AcceptAddressesIntegrationTest.class, () -> dataDir);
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

	private LoggedInUser owner;

	private String variable;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void aGlobalVariableWithTheFirstAddressOfTheExternalSystem() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		external.server().stubFor(post(urlEqualTo(TOKEN)).willReturn(okJson("{\"access_token\": \"token-1\"}")));
		owner = aMember();
		variable = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, "\"" + external.url() + "\"").toString()));
	}

	@Test
	void changeAcceptsTheNewAddressInTheTwoConnectorsOfTheSenderWhenItHasAcceptAddresses() {
		String invoker = uploadTheStatusDesk(owner);
		String first = makeConnector(owner, invoker, Map.of("url", reference, "apiKey", aKey()));
		String second = makeConnector(owner, invoker, Map.of("url", reference + "/tenant-7", "apiKey", aKey()));

		MvcTestResult change = changeToTheSecondAddress();

		GlobalVariableRequests.assertWaiting(change, Map.of(), 0);
		for (String connector : List.of(first, second)) {
			MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);
			assertThat(ConnectorRequests.addressesOf(read)).as("the accepted addresses")
				.containsExactly(external.localhostUrl());
			assertThat(ConnectorRequests.etagOf(read)).as("the revision number").isEqualTo("\"2\"");
			assertThatTheTestIsOk(connector);
		}
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader(HttpHeaders.HOST,
				equalTo(hostOf(external.localhostUrl()))));
		external.server().verify(1, getRequestedFor(urlEqualTo("/tenant-7/status")).withHeader(HttpHeaders.HOST,
				equalTo(hostOf(external.localhostUrl()))));
	}

	@Test
	void changeKeepsTheOldAddressOnlyInTheConnectorWhoseStepStillUsesItWhenItHasAcceptAddresses() {
		String invoker = InvokerChanges.upload(mvc, owner, "token-desk.xml",
				InvokerFiles.tokenDesk("{loginUrl}" + TOKEN).replace("<config>",
						"<config><item name=\"loginUrl\" access=\"public\" required=\"true\"/>"));
		String withAFixedStep = makeConnector(owner, invoker,
				Map.of("url", reference, "loginUrl", external.url(), "clientSecret", aKey()));
		String withoutAFixedAddress = makeConnector(owner, invoker,
				Map.of("url", reference, "loginUrl", reference, "clientSecret", aKey()));

		MvcTestResult change = changeToTheSecondAddress();

		GlobalVariableRequests.assertWaiting(change, Map.of(), 0);
		assertThat(StoredConnectors.addressesOf(mongo, withAFixedStep)).as("the addresses with a fixed step")
			.containsExactlyInAnyOrder(external.url(), external.localhostUrl());
		assertThat(StoredConnectors.addressesOf(mongo, withoutAFixedAddress)).as("the addresses without a fixed step")
			.containsExactly(external.localhostUrl());
		assertThatTheTestIsOk(withAFixedStep);
		external.server().verify(1,
				postRequestedFor(urlEqualTo(TOKEN)).withHeader(HttpHeaders.HOST, equalTo(hostOf(external.url()))));
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader(HttpHeaders.HOST,
				equalTo(hostOf(external.localhostUrl()))));
	}

	@Test
	void changeAcceptsTheNewAddressWhenTheSenderHasNoAccessToTheInvokerAnyMore() {
		LoggedInUser invokerOwner = aMember();
		String invoker = uploadTheStatusDesk(invokerOwner);
		shareTheInvoker(invokerOwner, invoker, "view");
		String connector = makeConnector(owner, invoker, Map.of("url", reference, "apiKey", aKey()));
		shareTheInvoker(invokerOwner, invoker, "none");
		assertThat(InvokerRequests.read(mvc, owner.sessionJwt(), invoker)).as("the read of the invoker by the sender")
			.hasStatus(HttpStatus.NOT_FOUND);

		MvcTestResult change = changeToTheSecondAddress();

		GlobalVariableRequests.assertWaiting(change, Map.of(), 0);
		assertThat(StoredConnectors.addressesOf(mongo, connector)).as("the accepted addresses")
			.containsExactly(external.localhostUrl());
		assertThatTheTestIsOk(connector);
	}

	private MvcTestResult changeToTheSecondAddress() {
		return GlobalVariableRequests.changeTextAndAcceptAddresses(mvc, owner.sessionJwt(), variable,
				external.localhostUrl());
	}

	private void assertThatTheTestIsOk(String connector) {
		MvcTestResult test = ConnectorRequests.test(mvc, owner.sessionJwt(), connector);
		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
	}

	private String makeConnector(LoggedInUser user, String invoker, Map<String, String> values) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, user.sessionJwt(),
				ConnectorRequests.body("Desk " + UUID.randomUUID(), invoker, values).toString()));
	}

	private String uploadTheStatusDesk(LoggedInUser user) {
		return InvokerChanges.upload(mvc, user, "status-desk.xml", InvokerFiles.statusDesk("{url}/status", true, ""));
	}

	private void shareTheInvoker(LoggedInUser invokerOwner, String invoker, String level) {
		assertThat(InvokerRequests.share(mvc, invokerOwner.sessionJwt(), invoker,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, owner), level)))
			.as("the share of the invoker").hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private static String aKey() {
		return "Key-" + UUID.randomUUID();
	}

	private static String hostOf(String url) {
		return url.replace("http://", "");
	}

}
