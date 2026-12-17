package io.opencelium.core.connector.test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A connector test sends its request through the effective proxy of the connector. With {@code inherit}, the request
 * goes through the global proxy of the tenant, with the proxy username and the proxy password, and an {@code https}
 * request goes through a tunnel of the global proxy. An own proxy of the connector gets the request in place of the
 * global proxy, also for a no-proxy host of the global proxy, and with {@code none} no proxy gets it. With
 * {@code inherit}, a host of the no-proxy hosts of the global proxy goes without a proxy, and so does each request
 * with {@code inherit} when the tenant has no global proxy, also right after the
 * tenant admin removed it. A proxy that answers 407, or that core cannot reach, gives the result {@code down} with the
 * reason {@code proxy} and no status code, and the read of the connector shows that result. No response and no log
 * line holds the proxy password.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1} with an HTTP port and an HTTPS port; the certificate
 * of the HTTPS port is self-signed, so a connector with an {@code https} URL has {@code tlsCertificateCheck} off. The
 * global proxy and the own proxy are 2 test proxies on {@code 127.0.0.1}, which record the method, the target and the
 * header {@code Proxy-Authorization} of each request. The tenant admin saves the global proxy through the settings
 * API. The invoker of the tests is {@link InvokerFiles#statusDesk}, and its test operation {@code getStatus} is
 * <code>GET {url}/status</code> with the header <code>X-Api-Key: {apiKey}</code>. The match of {@code *.acme.com} and
 * {@code api.acme.com} is a test of the no-proxy match alone, because no DNS server knows such a host.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorTestProxyTest {

	private static final String KEY = "proxy.servers";

	private static final String STATUS_FILE_NAME = "status-desk.xml";

	private static final String STATUS_PATH = "/status";

	private static final String TEST_URL = "{url}" + STATUS_PATH;

	private static final String USERNAME = "oc-proxy";

	private static final String OWN_USERNAME = "own-proxy";

	private static final String TEST = "$.test";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static FakeExternalSystem externalSystem;

	private static TestProxy globalProxy;

	private static TestProxy ownProxy;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestProxyTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** A new random proxy password for each test, fixed nowhere in the code. */
	private final String password = newPassword();

	@BeforeAll
	static void startTheExternalSystemAndTheProxies() {
		externalSystem = new FakeExternalSystem();
		globalProxy = new TestProxy();
		ownProxy = new TestProxy();
	}

	@AfterAll
	static void stopTheExternalSystemAndTheProxies() {
		ownProxy.close();
		globalProxy.close();
		externalSystem.close();
	}

	@BeforeEach
	void removeTheGlobalProxyAndResetTheFakes() {
		globalProxy.reset();
		ownProxy.reset();
		externalSystem.server().resetAll();
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
		MvcTestResult removal = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody(KEY, "[]"));
		assertThat(removal).as("the removal of the global proxy").hasStatusOk();
	}

	@Test
	void connectorTestGoesThroughTheGlobalProxyWithTheProxyUsernameAndTheProxyPasswordWhenTheConnectorInherits() {
		globalProxy.requireCredentials(USERNAME, password);
		saveTheGlobalProxy(globalProxy.url(), USERNAME, password, List.of());
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), body -> {
		});

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.contains(new ProxyRequest("GET", externalSystem.url() + STATUS_PATH,
					TestProxy.basicAuthorization(USERNAME, password)));
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey())));
	}

	@Test
	void connectorTestOpensATunnelThroughTheGlobalProxyWhenTheConnectorInheritsAndTheUrlIsHttps() {
		globalProxy.requireCredentials(USERNAME, password);
		saveTheGlobalProxy(globalProxy.url(), USERNAME, password, List.of());
		Connector connector = aConnectorOfANewOwner(externalSystem.httpsUrl(),
				body -> body.put("tlsCertificateCheck", false));

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.contains(new ProxyRequest("CONNECT", "127.0.0.1:" + externalSystem.server().httpsPort(),
					TestProxy.basicAuthorization(USERNAME, password)));
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey()))
			.withoutHeader("Proxy-Authorization"));
	}

	@Test
	void connectorTestGoesThroughTheOwnProxyAndNotTheGlobalProxyWhenTheConnectorHasAnOwnProxy() {
		String ownPassword = newPassword();
		ownProxy.requireCredentials(OWN_USERNAME, ownPassword);
		saveTheGlobalProxy(globalProxy.url(), USERNAME, password, List.of());
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), body -> body.set("proxy",
				ConnectorRequests.proxy("own", ownProxy.url(), OWN_USERNAME, ownPassword)));

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
		assertThat(ownProxy.requests()).as("the requests to the own proxy")
			.contains(new ProxyRequest("GET", externalSystem.url() + STATUS_PATH,
					TestProxy.basicAuthorization(OWN_USERNAME, ownPassword)));
		assertThat(globalProxy.requests()).as("the requests to the global proxy").isEmpty();
	}

	/** The no-proxy hosts belong to the global proxy, so they do not apply to the own proxy of a connector. */
	@Test
	void connectorTestGoesThroughTheOwnProxyWhenTheHostOfTheRequestIsANoProxyHostOfTheGlobalProxy() {
		saveTheGlobalProxy(globalProxy.url(), USERNAME, password, List.of("localhost", "127.0.0.1"));
		Connector connector = aConnectorOfANewOwner(externalSystem.url(),
				body -> body.set("proxy", ConnectorRequests.proxy("own", ownProxy.url(), null, null)));

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
		assertThat(ownProxy.requests()).as("the requests to the own proxy")
			.containsExactly(new ProxyRequest("GET", externalSystem.url() + STATUS_PATH, null));
		assertThat(globalProxy.requests()).as("the requests to the global proxy").isEmpty();
	}

	@Test
	void connectorTestGoesWithoutAProxyWhenTheConnectorHasNoneAndTheTenantHasAGlobalProxy() {
		saveTheGlobalProxy(globalProxy.url(), USERNAME, password, List.of());
		Connector connector = aConnectorOfANewOwner(externalSystem.url(),
				body -> body.set("proxy", ConnectorRequests.proxy("none", null, null, null)));

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
		assertThat(globalProxy.requests()).as("the requests to the global proxy").isEmpty();
		assertThat(ownProxy.requests()).as("the requests to the own proxy").isEmpty();
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey())));
	}

	/** The no-proxy host has no port, and the URL of the connector has the port of the external system. */
	@Test
	void connectorTestGoesWithoutTheGlobalProxyWhenTheHostOfTheRequestIsANoProxyHost() {
		saveTheGlobalProxy(globalProxy.url(), USERNAME, password, List.of("localhost", "127.0.0.1"));
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), body -> {
		});

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
		assertThat(globalProxy.requests()).as("the requests to the global proxy").isEmpty();
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey())));
	}

	/** {@code localhost} is another name of the same host, but the no-proxy match compares the names only. */
	@Test
	void connectorTestGoesThroughTheGlobalProxyWhenOnlyAnotherNameOfTheHostOfTheRequestIsANoProxyHost() {
		saveTheGlobalProxy(globalProxy.url(), null, null, List.of("localhost", "*.acme.com"));
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), body -> {
		});

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test")
			.containsEntry("status", "ok")
			.containsEntry("statusCode", 200);
		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.containsExactly(new ProxyRequest("GET", externalSystem.url() + STATUS_PATH, null));
	}

	/**
	 * The first test goes through the global proxy. The tenant admin then removes the global proxy, and the next test
	 * of the same connector goes without a proxy, without a restart.
	 */
	@Test
	void connectorTestGoesWithoutAProxyWhenTheConnectorInheritsAndTheTenantAdminRemovedTheGlobalProxy() {
		saveTheGlobalProxy(globalProxy.url(), null, null, List.of());
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), body -> {
		});
		assertThat(resultOf(test(connector))).as("the result of the test through the global proxy")
			.containsEntry("status", "ok");
		assertThat(globalProxy.requests()).as("the requests to the global proxy before the removal").hasSize(1);
		assertThat(SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody(KEY, "[]")))
			.as("the removal of the global proxy").hasStatusOk();
		globalProxy.reset();
		externalSystem.server().resetRequests();

		MvcTestResult test = test(connector);

		assertThat(resultOf(test)).as("the result of the test without a global proxy")
			.containsEntry("status", "ok")
			.containsEntry("reason", null)
			.containsEntry("statusCode", 200);
		assertThat(globalProxy.requests()).as("the requests to the global proxy after the removal").isEmpty();
		externalSystem.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS_PATH))
			.withHeader("X-Api-Key", equalTo(connector.apiKey())));
	}

	/** The proxy password of the global proxy is not the one that the proxy requires. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http", "https" })
	void connectorTestGivesDownWithProxyWithoutStatusCodeWhenTheGlobalProxyAnswers407(String scheme) {
		globalProxy.requireCredentials(USERNAME, password);
		saveTheGlobalProxy(globalProxy.url(), USERNAME, newPassword(), List.of());
		Connector connector = "http".equals(scheme) ? aConnectorOfANewOwner(externalSystem.url(), body -> {
		}) : aConnectorOfANewOwner(externalSystem.httpsUrl(), body -> body.put("tlsCertificateCheck", false));

		MvcTestResult test = test(connector);

		assertDownWithProxy("the result of the test", resultOf(test));
		assertDownWithProxy("the result in the read", resultAt(read(connector), TEST));
		assertThat(globalProxy.requests()).as("the requests to the global proxy").isNotEmpty();
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.isEmpty();
	}

	/** The port was free a moment ago, and no server listens on it. */
	@Test
	void connectorTestGivesDownWithProxyWithoutStatusCodeWhenCoreCannotReachTheGlobalProxy() throws IOException {
		saveTheGlobalProxy("http://127.0.0.1:" + aClosedPort(), USERNAME, password, List.of());
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), body -> {
		});

		MvcTestResult test = test(connector);

		assertDownWithProxy("the result of the test", resultOf(test));
		assertDownWithProxy("the result in the read", resultAt(read(connector), TEST));
		assertThat(externalSystem.server().findAll(anyRequestedFor(anyUrl()))).as("the requests of the test")
			.isEmpty();
	}

	/**
	 * The global proxy gets the proxy password and refuses it, so core has the proxy password in a request and in an
	 * error. The basic authentication of the header {@code Proxy-Authorization} is the proxy password too.
	 */
	@Test
	void connectorTestShowsTheProxyPasswordInNoResponseAndNoLogLineWhenTheGlobalProxyRefusesIt(CapturedOutput output) {
		String refusedPassword = newPassword();
		String header = TestProxy.basicAuthorization(USERNAME, refusedPassword);
		globalProxy.requireCredentials(USERNAME, password);
		saveTheGlobalProxy(globalProxy.url(), USERNAME, refusedPassword, List.of());
		Connector connector = aConnectorOfANewOwner(externalSystem.url(), body -> {
		});

		MvcTestResult test = test(connector);
		MvcTestResult read = read(connector);

		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.contains(new ProxyRequest("GET", externalSystem.url() + STATUS_PATH, header));
		String[] hidden = { refusedPassword, header.substring("Basic ".length()) };
		assertThat(LoginRequests.bodyOf(test)).as("the body of the test").doesNotContain(hidden);
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(hidden);
		assertThat(output.getAll()).as("the log").doesNotContain(hidden);
	}

	/** The result is {@code down} with the reason {@code proxy} and without a status code. */
	private static void assertDownWithProxy(String description, Map<String, Object> result) {
		assertThat(result).as(description)
			.containsEntry("status", "down")
			.containsEntry("reason", "proxy")
			.containsEntry("statusCode", null);
	}

	/**
	 * The tenant admin saves the global proxy with the ID {@code main}; a field that is {@code null} is not in the
	 * item. The assertion fails when the save does not succeed.
	 */
	private void saveTheGlobalProxy(String url, String username, String proxyPassword, List<String> noProxyHosts) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("id", "main");
		item.put("url", url);
		item.put("username", username);
		item.put("password", proxyPassword);
		item.put("no-proxy-hosts", noProxyHosts);
		item.values().removeIf(value -> value == null);
		MvcTestResult save = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody(KEY, "[" + JSON.writeValueAsString(item) + "]"));
		assertThat(save).as("the save of the global proxy").hasStatusOk();
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker, and its make of the connector {@code Status Prod}
	 * with the URL as the value of {@code url} and a protected value that occurs in no other place as {@code apiKey}.
	 *
	 * @param moreFields adds more fields to the body of the make, for example {@code proxy}
	 */
	private Connector aConnectorOfANewOwner(String url, Consumer<ObjectNode> moreFields) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, STATUS_FILE_NAME,
				InvokerFiles.statusDesk(TEST_URL, true, ""));
		String apiKey = "Key-" + UUID.randomUUID();
		ObjectNode body = ConnectorRequests.body("Status Prod", invokerKey, Map.of("url", url, "apiKey", apiKey));
		moreFields.accept(body);
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
		return new Connector(owner, key, apiKey);
	}

	private MvcTestResult test(Connector connector) {
		return ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
	}

	/** The read of the connector by its owner, which must succeed. */
	private MvcTestResult read(Connector connector) {
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		assertThat(read).as("the read of the connector").hasStatusOk();
		return read;
	}

	/** The result in the body of a test with the status code 200. */
	private static Map<String, Object> resultOf(MvcTestResult test) {
		assertThat(test).as("the test").hasStatusOk();
		return resultAt(test, "$");
	}

	/** The JSON object at the path of the body of the response. */
	private static Map<String, Object> resultAt(MvcTestResult response, String path) {
		return JsonPath.read(LoginRequests.bodyOf(response), path);
	}

	/** A port of the loopback address on which no server listens: a free port, closed again at once. */
	private static int aClosedPort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
			return socket.getLocalPort();
		}
	}

	/** A new random proxy password, so that the plaintext of each case is unique and fixed nowhere in the code. */
	private static String newPassword() {
		return "Proxy-" + UUID.randomUUID();
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner  the logged-in owner of the connector and of its invoker
	 * @param key    the connector key
	 * @param apiKey the protected value of {@code apiKey}
	 */
	private record Connector(LoggedInUser owner, String key, String apiKey) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

}
