package io.opencelium.core.connector.session;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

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
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorSessionNewValueIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String TOKEN = "/oauth/token";

	private static final String LOGIN = "/oauth/login";

	private static final String STATUS = "/status";

	private static final String LIFETIME = "3600";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSessionNewValueIntegrationTest.class, () -> dataDir);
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

	private final String firstToken = "Token-" + UUID.randomUUID();

	private final String secondToken = "Token-" + UUID.randomUUID();

	private StoredGlobalVariables storage;

	private LoggedInUser owner;

	private Made region;

	private Made tenant;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void anOwnerWithTwoGlobalVariablesAndAnExternalSystemThatGivesTheFirstToken() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		answerWithTheToken(firstToken);
		storage = new StoredGlobalVariables(mongo, tenantRunner, secrets);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		region = makeVariable("\"eu\"");
		tenant = makeVariable("\"tenant-7\"");
	}

	@Test
	void readShowsNoSessionAndTheNextTestSendsTheStepAgainAndKeepsItsTokenWhenAVariableGetsANewValue() {
		String connector = makeConnector(InvokerFiles.tokenDeskWithLifetime("{url}" + TOKEN, LIFETIME));
		Set<String> secretsBefore = storage.secretIds();
		assertOk("the first test", test(connector));
		change(tenant, FIRST_ETAG, "{\"description\": \"The tenant of the desk.\"}");
		assertThat(sessionStatusOf(connector)).as("the session after the description").isEqualTo("active");

		change(tenant, SECOND_ETAG, "{\"value\": \"tenant-8\"}");

		assertThat(sessionStatusOf(connector)).as("the session after the value").isEqualTo("none");
		external.server().resetRequests();
		answerWithTheToken(secondToken);
		assertOk("the second test", test(connector));
		assertThat(requests()).as("the requests of the second test")
			.containsExactly("POST /eu/tenant-8" + TOKEN, "GET /eu/tenant-8" + STATUS);
		assertThat(sessionStatusOf(connector)).as("the session after the second test").isEqualTo("active");
		assertThat(plaintextsOfTheSecretsAfter(secretsBefore)).as("the kept values").containsExactly(secondToken);
		assertOk("the third test", test(connector));
		assertThat(requests()).as("the requests of the second and the third test")
			.containsExactly("POST /eu/tenant-8" + TOKEN, "GET /eu/tenant-8" + STATUS, "GET /eu/tenant-8" + STATUS);
		assertThat(tokensOfTheStatusRequests()).as("the tokens of the second and the third test")
			.containsExactly("Bearer " + secondToken, "Bearer " + secondToken);
	}

	/// Core keeps the session ID of the second test although its next step fails. The kept token of the first test must
	/// not stay beside it: the third test would send this token to the new tenant.
	@Test
	void connectorTestUsesNoTokenOfTheOldValueWhenOnlyTheFirstStepSucceededAfterTheNewValue() {
		String connector = makeConnector(InvokerFiles.chainDeskWithLifetimes(LIFETIME, LIFETIME));
		String secondSession = "Session-" + UUID.randomUUID();
		Set<String> secretsBefore = storage.secretIds();
		answerWithTheSession("Session-" + UUID.randomUUID());
		assertOk("the first test", test(connector));
		change(tenant, FIRST_ETAG, "{\"value\": \"tenant-8\"}");
		answerWithTheSession(secondSession);
		external.server().stubFor(post(urlPathMatching(".*" + TOKEN)).willReturn(serverError()));

		MvcTestResult second = test(connector);

		assertThat(second).as("the second test").hasStatusOk();
		assertThat(second).bodyJson().extractingPath("$.status").as("the second test").isEqualTo("down");
		assertThat(plaintextsOfTheSecretsAfter(secretsBefore)).as("the kept values").containsExactly(secondSession);
		external.server().resetRequests();
		answerWithTheToken(secondToken);
		assertOk("the third test", test(connector));
		assertThat(tokensOfTheStatusRequests()).as("the tokens of the third test")
			.containsExactly("Bearer " + secondToken);
	}

	/// The older version also wrote the new value without a value ID, so no value ID shows that the token is old.
	@Test
	void connectorTestSendsTheStepOneTimeWhenAnOlderVersionKeptTheSessionAndWroteTheNewValue() {
		String connector = makeConnector(InvokerFiles.tokenDeskWithLifetime("{url}" + TOKEN, LIFETIME));
		StoredGlobalVariables.removeTheValueId(mongo, region.key());
		StoredGlobalVariables.removeTheValueId(mongo, tenant.key());
		assertOk("the first test", test(connector));
		StoredConnectors.removeTheValueIds(mongo, connector);
		change(tenant, FIRST_ETAG, "{\"value\": \"tenant-8\"}");
		StoredGlobalVariables.removeTheValueId(mongo, tenant.key());
		assertThat(sessionStatusOf(connector)).as("the session of the older version").isEqualTo("none");
		external.server().resetRequests();
		answerWithTheToken(secondToken);

		assertOk("the second test", test(connector));
		assertOk("the third test", test(connector));

		assertThat(requests()).as("the requests of the second and the third test")
			.containsExactly("POST /eu/tenant-8" + TOKEN, "GET /eu/tenant-8" + STATUS, "GET /eu/tenant-8" + STATUS);
		assertThat(tokensOfTheStatusRequests()).as("the tokens of the second and the third test")
			.containsExactly("Bearer " + secondToken, "Bearer " + secondToken);
	}

	private static void answerWithTheToken(String token) {
		external.server().stubFor(post(urlPathMatching(".*" + TOKEN))
			.willReturn(okJson("{\"access_token\": \"" + token + "\"}")));
	}

	private static void answerWithTheSession(String session) {
		external.server().stubFor(post(urlPathMatching(".*" + LOGIN))
			.willReturn(okJson("{\"session\": \"" + session + "\"}")));
	}

	private static List<String> requests() {
		return external.server().findAll(anyRequestedFor(anyUrl()))
			.stream()
			.map(request -> request.getMethod().getName() + " " + request.getUrl())
			.toList();
	}

	private static List<String> tokensOfTheStatusRequests() {
		return external.server().findAll(getRequestedFor(urlPathMatching(".*" + STATUS)))
			.stream()
			.map(request -> request.getHeader(HttpHeaders.AUTHORIZATION))
			.toList();
	}

	private static void assertOk(String description, MvcTestResult test) {
		assertThat(test).as(description).hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").as(description).isEqualTo("ok");
	}

	private String sessionStatusOf(String connector) {
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);
		assertThat(read).as("the read of the connector").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(read), "$.session.status");
	}

	private List<String> plaintextsOfTheSecretsAfter(Set<String> secretsBefore) {
		Set<String> added = new HashSet<>(storage.secretIds());
		added.removeAll(secretsBefore);
		return added.stream().map(storage::plaintextOf).toList();
	}

	private MvcTestResult test(String connector) {
		return ConnectorRequests.test(mvc, owner.sessionJwt(), connector);
	}

	private String makeConnector(String invokerFile) {
		String invoker = InvokerChanges.upload(mvc, owner, "desk.xml", invokerFile);
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk Prod", invoker,
						Map.of("url", external.url() + "/" + referenceTo(region) + "/" + referenceTo(tenant),
								"clientSecret", "Secret-" + UUID.randomUUID()))
					.toString()));
	}

	private Made makeVariable(String valueJson) {
		String name = GlobalVariableRequests.aName();
		return new Made(GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, valueJson).toString())), name);
	}

	private void change(Made variable, String ifMatch, String body) {
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), ifMatch, body))
			.as("the change of the global variable").hasStatusOk();
	}

	private static String referenceTo(Made variable) {
		return "{#global." + variable.name() + "}";
	}

	private record Made(String key, String name) {

	}

}
