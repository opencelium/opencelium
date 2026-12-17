package io.opencelium.core.connector.session;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A connector session never keeps a value without the outcome of its test. The test writes the values of the steps
 * before it sends the test request, so a test request that gives no outcome ends them again, and the steps that end
 * without an outcome keep nothing:
 * <ul>
 * <li>A step value moves the address of the final URL of a later step. The test gives the status code 409 and
 * {@code no-address}, core sends no request of that step, and it keeps no value.</li>
 * <li>A step value moves the address of the final URL of the test request. The test gives the status code 409 and
 * {@code no-address}, the external system gets no test request, and the value that the first step kept is gone.</li>
 * <li>A step value has a line break and goes into a header of the test request. The request client refuses the header
 * before it sends it, so the test ends with an exception, which a deployment answers with the status code 500, and the
 * value that the first step kept is gone.</li>
 * </ul>
 * In each case the read shows the connector session {@code none} and the result {@code not-tested}, the secret storage
 * of the tenant has no secret that it did not have before the test, and no response and no log line holds the value.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}. Each invoker has the step item {@code accessToken} with
 * the lifetime 3600 seconds. The token endpoint gives the token as the field {@code access_token}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorSessionEndTest {

	private static final String TOKEN_PATH = "/oauth/token";

	private static final String EXCHANGE_PATH = "/oauth/exchange";

	private static final String STATUS_PATH = "/status";

	private static final String TENANT_SECRETS = "tenant_secrets";

	/** The invoker file name of the tests whose file is {@link #movingDesk(int)} or {@link #movingChain(int)}. */
	private static final String FILE_NAME = "moving-desk.xml";

	/** The invoker file name of the token desk of {@link InvokerFiles}. */
	private static final String TOKEN_FILE_NAME = "token-desk.xml";

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSessionEndTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	MongoTemplate mongo;

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.close();
	}

	@BeforeEach
	void resetTheExternalSystem() {
		externalSystem.server().resetAll();
	}

	/**
	 * The token moves the host of the test request to {@code localhost}, which is the same server, so a request that core
	 * sends by mistake reaches the external system at {@code /moved}.
	 */
	@Test
	void connectorTestGivesNoAddressAndKeepsNoValueWhenAStepValueMovesTheAddressOfTheTestRequest(
			CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner(FILE_NAME, movingDesk(externalSystem.server().port()));
		String token = "localhost:" + externalSystem.server().port() + "/moved?";
		answerJson(TOKEN_PATH, "{\"access_token\": \"" + token + "\"}");
		answerTheStatus();
		Set<String> secretsBefore = secretIds();

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "no-address");
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH);
		assertNothingKept(connector, secretsBefore, token, test, output);
	}

	@Test
	void connectorTestGivesNoAddressAndKeepsNoValueWhenAStepValueMovesTheAddressOfALaterStep(CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner(FILE_NAME, movingChain(externalSystem.server().port()));
		String session = "localhost:" + externalSystem.server().port() + "/moved?";
		answerJson(TOKEN_PATH, "{\"session\": \"" + session + "\"}");
		answerJson(EXCHANGE_PATH, "{\"access_token\": \"Token-" + UUID.randomUUID() + "\"}");
		answerTheStatus();
		Set<String> secretsBefore = secretIds();

		MvcTestResult test = test(connector);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "no-address");
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH);
		assertNothingKept(connector, secretsBefore, session, test, output);
	}

	/**
	 * The token has a line break. The request client refuses the header {@code Authorization} of the test request, so no
	 * test request goes out and the test ends with an exception.
	 */
	@Test
	void connectorTestFailsAndKeepsNoValueWhenAStepValueWithALineBreakGoesIntoAHeaderOfTheTestRequest(
			CapturedOutput output) {
		Connector connector = aConnectorOfANewOwner(TOKEN_FILE_NAME,
				InvokerFiles.tokenDeskWithLifetime("{url}" + TOKEN_PATH, "3600"));
		String marker = "Marker-" + UUID.randomUUID();
		answerJson(TOKEN_PATH, "{\"access_token\": \"" + marker + "\\nX-Injected: 1\"}");
		answerTheStatus();
		Set<String> secretsBefore = secretIds();

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasFailed();
		assertThat(causesOf(test.getUnresolvedException())).as("the exception of the test and its causes")
			.hasAtLeastOneElementOfType(IllegalStateException.class);
		assertThat(requestsAtTheExternalSystem()).as("the requests at the external system")
			.containsExactly("POST " + TOKEN_PATH);
		assertNothingKept(connector, secretsBefore, marker, test, output);
	}

	/**
	 * The read shows the connector session {@code none} and no result of a test, the secret storage has no new secret, and
	 * no response, no message of an exception and no log line holds the value of the step.
	 */
	private void assertNothingKept(Connector connector, Set<String> secretsBefore, String value, MvcTestResult test,
			CapturedOutput output) {
		MvcTestResult read = ConnectorRequests.read(mvc, connector.owner().sessionJwt(), connector.key());
		assertThat(read).as("the read of the connector").hasStatusOk();
		assertThat(objectAt(read, "$.session")).as("the session of the read")
			.containsOnlyKeys("status", "expiresAt")
			.containsEntry("status", "none")
			.containsEntry("expiresAt", null);
		assertThat(objectAt(read, "$.test")).as("the result of the read").containsEntry("status", "not-tested");
		assertThat(secretIds()).as("the secrets of the tenant after the test").isEqualTo(secretsBefore);
		if (test.getUnresolvedException() == null) {
			assertThat(LoginRequests.bodyOf(test)).as("the body of the test").doesNotContain(value);
		}
		else {
			causesOf(test.getUnresolvedException()).forEach(cause -> assertThat(String.valueOf(cause.getMessage()))
				.as("the message of %s", cause.getClass())
				.doesNotContain(value));
		}
		assertThat(LoginRequests.bodyOf(read)).as("the body of the read").doesNotContain(value);
		assertThat(output.getAll()).as("the log").doesNotContain(value);
	}

	/**
	 * The invoker with the step {@code login}, whose item {@code accessToken} has a lifetime, and the test operation
	 * {@code getStatus}, whose URL has {@code accessToken} in its user information. The address of that URL is the address
	 * of the external system before the step, and the token can move it.
	 *
	 * @param port the port of the external system, which the URL of the test operation names
	 */
	private static String movingDesk(int port) {
		return """
				<invoker formatVersion="1">
				  <name>Moving Desk</name>
				  <config>
				    <item name="url" access="public" required="true"/>
				    <item name="clientSecret" access="protected" required="true"/>
				    <item name="accessToken" access="private" lifetime="3600">{#login.body.$.access_token}</item>
				  </config>
				  <authentication>
				    <operation id="login" name="Get a token">
				      <request method="POST" url="{url}%s">
				        <headers>
				          <header name="X-Client-Secret">{clientSecret}</header>
				        </headers>
				      </request>
				      <responses>
				        <response status="200"/>
				      </responses>
				    </operation>
				  </authentication>
				  <operations test="getStatus">
				    <operation id="getStatus" name="Get the status">
				      <request method="GET" url="http://{accessToken}@127.0.0.1:%d%s"/>
				      <responses>
				        <response status="200"/>
				      </responses>
				    </operation>
				  </operations>
				</invoker>
				""".formatted(TOKEN_PATH, port, STATUS_PATH);
	}

	/**
	 * The invoker with the step {@code login}, whose item {@code sessionId} has a lifetime, the step {@code exchange},
	 * whose URL has {@code sessionId} in its user information and whose item {@code accessToken} the test operation uses.
	 * The token endpoint is the step {@code login}, and the step {@code exchange} is at {@link #EXCHANGE_PATH}.
	 *
	 * @param port the port of the external system, which the URL of the step {@code exchange} names
	 */
	private static String movingChain(int port) {
		return """
				<invoker formatVersion="1">
				  <name>Moving Chain</name>
				  <config>
				    <item name="url" access="public" required="true"/>
				    <item name="clientSecret" access="protected" required="true"/>
				    <item name="sessionId" access="private" lifetime="3600">{#login.body.$.session}</item>
				    <item name="accessToken" access="private">{#exchange.body.$.access_token}</item>
				  </config>
				  <authentication>
				    <operation id="login" name="Log in">
				      <request method="POST" url="{url}%s">
				        <headers>
				          <header name="X-Client-Secret">{clientSecret}</header>
				        </headers>
				      </request>
				      <responses>
				        <response status="200"/>
				      </responses>
				    </operation>
				    <operation id="exchange" name="Exchange the session">
				      <request method="POST" url="http://{sessionId}@127.0.0.1:%d%s"/>
				      <responses>
				        <response status="200"/>
				      </responses>
				    </operation>
				  </authentication>
				  <operations test="getStatus">
				    <operation id="getStatus" name="Get the status">
				      <request method="GET" url="{url}%s">
				        <headers>
				          <header name="Authorization">Bearer {accessToken}</header>
				        </headers>
				      </request>
				      <responses>
				        <response status="200"/>
				      </responses>
				    </operation>
				  </operations>
				</invoker>
				""".formatted(TOKEN_PATH, port, EXCHANGE_PATH, STATUS_PATH);
	}

	/** The test operation gets the status code 200 without a body. */
	private static void answerTheStatus() {
		externalSystem.server().stubFor(get(urlPathEqualTo(STATUS_PATH)).willReturn(aResponse().withStatus(200)));
	}

	/** Each {@code POST} to the path gets the status code 200 and the JSON body. */
	private static void answerJson(String path, String body) {
		externalSystem.server().stubFor(post(urlPathEqualTo(path))
			.willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body)));
	}

	/** The method and the path of each request at the external system, in the order of arrival. */
	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.server().findAll(anyRequestedFor(anyUrl())).stream()
			.map(request -> request.getMethod().getName() + " " + request.getUrl())
			.toList();
	}

	/** The JSON object at the path of the body of the response. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> objectAt(MvcTestResult response, String path) {
		Object result = JsonPath.using(Configuration.defaultConfiguration().addOptions(Option.SUPPRESS_EXCEPTIONS))
			.parse(LoginRequests.bodyOf(response))
			.read(path);
		assertThat(result).as("the object at %s", path).isInstanceOf(Map.class);
		return (Map<String, Object>) result;
	}

	/** The exception and each cause of it, in order. */
	private static List<Throwable> causesOf(Throwable exception) {
		List<Throwable> causes = new ArrayList<>();
		for (Throwable cause = exception; cause != null && !causes.contains(cause); cause = cause.getCause()) {
			causes.add(cause);
		}
		return causes;
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	private Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(TENANT_SECRETS).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

	private MvcTestResult test(Connector connector) {
		return ConnectorRequests.test(mvc, connector.owner().sessionJwt(), connector.key());
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker file, which has the items {@code url} and
	 * {@code clientSecret}, and its connector {@code Token Prod} with the URL of the external system as {@code url} and a
	 * protected value of {@code clientSecret}.
	 */
	private Connector aConnectorOfANewOwner(String fileName, String file) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, fileName, file);
		Map<String, String> values = new HashMap<>();
		values.put("url", externalSystem.url());
		values.put("clientSecret", "Secret-" + UUID.randomUUID());
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Token Prod", invokerKey, values).toString()));
		return new Connector(owner, key);
	}

	/**
	 * A connector of the tests.
	 *
	 * @param owner the logged-in owner of the connector and of its invoker
	 * @param key   the connector key
	 */
	private record Connector(LoggedInUser owner, String key) {

		@Override
		public String toString() {
			return "Connector[key=" + key + "]";
		}

	}

}
