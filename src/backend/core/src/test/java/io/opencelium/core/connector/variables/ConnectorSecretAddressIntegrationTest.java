package io.opencelium.core.connector.variables;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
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
import io.opencelium.core.testsupport.GlobalVariableRequests.SecretVariable;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.StoredGlobalVariables;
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

/// With `execute` on a secret, an OpenCelium user cannot read it. Without these rules, that user could send it to an own
/// server or through an own proxy. The external system has 2 addresses, so a request that core sends by mistake arrives.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorSecretAddressIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String TOKEN = "/oauth/token";

	private static final String PROXY_URL = "http://proxy.acme.com:3128";

	private static final String ACCEPT = "{\"acceptAddresses\": true}";

	/// A protected item that no rule changes. Core writes its plain text into the secret storage.
	private static final String PLAIN_KEY = "plainKey";

	private static FakeExternalSystem external;

	private enum BrokenRule {

		NO_TLS_CERTIFICATE_CHECK("no-tls-certificate-check", "clientSecret"),

		HTTP_ADDRESS_BEHIND_AN_OWN_PROXY("http-behind-own-proxy", "clientSecret"),

		ANOTHER_ADDRESS("address-not-of-secret", "clientSecret"),

		ANOTHER_ADDRESS_OF_A_STEP("address-not-of-secret", "clientSecret"),

		SECOND_SECRET_WITHOUT_THE_ADDRESS("address-not-of-secret", "secondSecret");

		private final String problem;

		private final String item;

		BrokenRule(String problem, String item) {
			this.problem = problem;
			this.item = item;
		}

	}

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorSecretAddressIntegrationTest.class, () -> dataDir);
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

	private final String secret = "Secret-" + UUID.randomUUID();

	private LoggedInUser owner;

	private String invoker;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void anOwnerWithAnInvokerThatHasTheAddressOfItsStepInAnItem() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		external.server().stubFor(post(urlEqualTo(TOKEN)).willReturn(okJson("{\"access_token\": \"token-1\"}")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invoker = InvokerChanges.upload(mvc, owner, "token-desk.xml",
				InvokerFiles.tokenDesk("{loginUrl}" + TOKEN).replace("<config>", """
						<config>
						<item name="loginUrl" access="public" required="true"/>
						<item name="secondSecret" access="protected"/>
						<item name="plainKey" access="protected"/>
						"""));
	}

	@ParameterizedTest
	@EnumSource
	void makeKeepsNothingOnlyWhileAConnectorWithASecretBreaksTheRule(BrokenRule rule) {
		SecretVariable variable = makeASecret(external.url());
		ObjectNode correct = bodyWith(variable.reference());
		valuesOf(correct).put(PLAIN_KEY, aKey());
		ObjectNode broken = correct.deepCopy();
		breakTheRule(rule, broken);
		ObjectNode brokenWithoutASecret = broken.deepCopy();
		giveEachCredentialAPlainText(brokenWithoutASecret);
		Set<String> secretsBefore = secretIds();

		MvcTestResult refused = make(broken);

		assertRefused(refused, rule);
		assertThat(LoginRequests.bodyOf(ConnectorRequests.list(mvc, owner.sessionJwt()))).as("the connectors")
			.doesNotContain(broken.get("name").asString());
		assertThat(secretIds()).as("the stored secrets").isEqualTo(secretsBefore);
		assertThat(make(correct)).as("the make that keeps the rule").hasStatus(HttpStatus.CREATED);
		brokenWithoutASecret.put("name", "Desk without a secret");
		assertThat(make(brokenWithoutASecret)).as("the make without a secret global variable")
			.hasStatus(HttpStatus.CREATED);
	}

	@ParameterizedTest
	@EnumSource
	void changeValuesKeepsNothingWhenAConnectorWithASecretWouldBreakTheRule(BrokenRule rule) {
		ObjectNode body = bodyWith(makeASecret(external.url()).reference());
		String connector = ConnectorRequests.keyOf(make(body));
		Document before = StoredConnectors.connector(mongo, connector);
		ObjectNode change = JSON.createObjectNode();
		breakTheRule(rule, change);
		if (rule == BrokenRule.ANOTHER_ADDRESS || rule == BrokenRule.ANOTHER_ADDRESS_OF_A_STEP) {
			change.put("acceptAddresses", true);
		}
		// The TLS certificate check and the proxy change alone here: core must not examine a rule only for new values.
		if (change.has("values")) {
			valuesOf(change).put(PLAIN_KEY, aKey());
		}
		Set<String> secretsBefore = secretIds();

		assertRefused(ConnectorRequests.changeValues(mvc, owner, connector, change.toString()), rule);

		assertThat(StoredConnectors.connector(mongo, connector)).as("the stored connector").isEqualTo(before);
		assertThat(secretIds()).as("the stored secrets").isEqualTo(secretsBefore);
	}

	@ParameterizedTest
	@EnumSource
	void changeValuesKeepsNothingWhenAConnectorThatBreaksTheRuleWouldGetASecret(BrokenRule rule) {
		String reference = makeASecret(external.url()).reference();
		ObjectNode body = bodyWith(reference);
		breakTheRule(rule, body);
		ObjectNode change = JSON.createObjectNode();
		change.put("tlsCertificateCheck", rule != BrokenRule.NO_TLS_CERTIFICATE_CHECK);
		change.set("values", body.get("values").deepCopy());
		valuesOf(change).put(PLAIN_KEY, aKey());
		giveEachCredentialAPlainText(body);
		String connector = ConnectorRequests.keyOf(make(body));
		Document before = StoredConnectors.connector(mongo, connector);
		Set<String> secretsBefore = secretIds();

		assertRefused(ConnectorRequests.changeValues(mvc, owner, connector, change.toString()), rule);

		assertThat(StoredConnectors.connector(mongo, connector)).as("the stored connector").isEqualTo(before);
		assertThat(secretIds()).as("the stored secrets").isEqualTo(secretsBefore);
		String correct = """
				{ "acceptAddresses": true, "tlsCertificateCheck": true, "proxy": null,
				  "values": { "url": "%1$s", "loginUrl": "%1$s", "clientSecret": "%2$s", "secondSecret": null } }
				""".formatted(external.url(), reference);
		assertThat(ConnectorRequests.changeValues(mvc, owner, connector, correct))
			.as("the change that keeps each rule").hasStatusOk();
	}

	@Test
	void connectorTestSendsNoRequestAndTheOwnerCannotAcceptTheAddressUntilTheSecretHasItAgain() {
		SecretVariable variable = makeASecret(external.url(), external.localhostUrl());
		String connector = ConnectorRequests.keyOf(make(bodyWith(variable.reference())));
		GlobalVariableRequests.change(mvc, owner, variable.key(),
				"{\"addresses\": [\"" + external.localhostUrl() + "\"]}");

		assertNewAddress(test(connector), external.url());
		assertRefused(ConnectorRequests.changeValues(mvc, owner, connector, ACCEPT), BrokenRule.ANOTHER_ADDRESS);
		assertNewAddress(test(connector), external.url());
		assertThatNoRequestWentOut();

		GlobalVariableRequests.change(mvc, owner, variable.key(),
				"{\"addresses\": [\"" + external.url() + "\"], \"value\": \"" + secret + "\"}");
		assertThatTheTestSendsTheSecretTo(external.url(), connector);
	}

	@Test
	void connectorTestSendsNoRequestUntilTheOwnerAcceptsTheAddressWhenAnotherGlobalVariableGetsANewHost() {
		SecretVariable variable = makeASecret(external.url(), external.localhostUrl());
		String urlName = GlobalVariableRequests.aName();
		String url = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(urlName, "\"" + external.url() + "\"").toString()));
		ObjectNode body = bodyWith(variable.reference());
		valuesOf(body).put("url", "{#global." + urlName + "}").put("loginUrl", "{#global." + urlName + "}");
		String connector = ConnectorRequests.keyOf(make(body));
		GlobalVariableRequests.change(mvc, owner, url, "{\"value\": \"" + external.localhostUrl() + "\"}");

		assertNewAddress(test(connector), external.localhostUrl());
		assertThatNoRequestWentOut();

		assertThat(ConnectorRequests.changeValues(mvc, owner, connector, ACCEPT)).as("the acceptance of the owner")
			.hasStatusOk();
		assertThatTheTestSendsTheSecretTo(external.localhostUrl(), connector);
	}

	/// No request gives this state: the test writes it into the database.
	@ParameterizedTest
	@EnumSource(names = { "NO_TLS_CERTIFICATE_CHECK", "HTTP_ADDRESS_BEHIND_AN_OWN_PROXY" })
	void connectorTestGivesTheMessageForADeletedGlobalVariableWhenTheStoredConnectorBreaksTheRule(BrokenRule rule) {
		SecretVariable variable = makeASecret(external.url());
		String connector = ConnectorRequests.keyOf(make(bodyWith(variable.reference())));
		if (rule == BrokenRule.NO_TLS_CERTIFICATE_CHECK) {
			StoredConnectors.setField(mongo, connector, "tlsCertificateCheck", false);
		}
		else {
			StoredConnectors.setField(mongo, connector, "proxy",
					new Document("mode", "own").append("url", PROXY_URL));
		}

		MvcTestResult broken = test(connector);
		StoredGlobalVariables.remove(mongo, variable.key());
		MvcTestResult deleted = test(connector);

		LoginRequests.assertProblem(broken, HttpStatus.CONFLICT, "global-variable-not-usable");
		LoginRequests.assertProblem(deleted, HttpStatus.CONFLICT, "global-variable-not-usable");
		assertThat(detailOf(broken)).contains("clientSecret", variable.name()).isEqualTo(detailOf(deleted));
		assertThatNoRequestWentOut();
	}

	/// Works for the body of a make and of a change of the values.
	private void breakTheRule(BrokenRule rule, ObjectNode body) {
		switch (rule) {
			case NO_TLS_CERTIFICATE_CHECK -> body.put("tlsCertificateCheck", false);
			case HTTP_ADDRESS_BEHIND_AN_OWN_PROXY ->
				body.set("proxy", ConnectorRequests.proxy("own", PROXY_URL, null, null));
			case ANOTHER_ADDRESS -> valuesOf(body).put("url", external.localhostUrl());
			case ANOTHER_ADDRESS_OF_A_STEP -> valuesOf(body).put("loginUrl", external.localhostUrl());
			case SECOND_SECRET_WITHOUT_THE_ADDRESS ->
				valuesOf(body).put("secondSecret", makeASecret(external.localhostUrl()).reference());
		}
	}

	private static void giveEachCredentialAPlainText(ObjectNode body) {
		valuesOf(body).put("clientSecret", aKey()).put("secondSecret", aKey());
	}

	private static String aKey() {
		return "Key-" + UUID.randomUUID();
	}

	/// Adds the object to a body that has none.
	private static ObjectNode valuesOf(ObjectNode body) {
		return body.withObjectProperty("values");
	}

	private Set<String> secretIds() {
		return new StoredGlobalVariables(mongo, tenantRunner, secrets).secretIds();
	}

	private ObjectNode bodyWith(String clientSecret) {
		ObjectNode body = JSON.createObjectNode();
		body.put("name", "Desk " + UUID.randomUUID());
		body.put("invoker", invoker);
		body.putObject("values")
			.put("url", external.url())
			.put("loginUrl", external.url())
			.put("clientSecret", clientSecret);
		return body;
	}

	private SecretVariable makeASecret(String... addresses) {
		return GlobalVariableRequests.makeASecret(mvc, owner, secret, addresses);
	}

	private MvcTestResult make(ObjectNode body) {
		return ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString());
	}

	private MvcTestResult test(String connector) {
		return ConnectorRequests.test(mvc, owner.sessionJwt(), connector);
	}

	private void assertRefused(MvcTestResult response, BrokenRule rule) {
		ConnectorRequests.assertRefusesOnlyTheItems(response, rule.problem, rule.item);
		assertThat(LoginRequests.bodyOf(response)).as("the response").doesNotContain(secret);
	}

	private static void assertNewAddress(MvcTestResult test, String address) {
		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, "new-address");
		assertThat(test).bodyJson().extractingPath("$.address").isEqualTo(address);
	}

	private void assertThatTheTestSendsTheSecretTo(String url, String connector) {
		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
		String host = url.replace("http://", "");
		external.server().verify(1, postRequestedFor(urlEqualTo(TOKEN)).withHeader(HttpHeaders.HOST, equalTo(host))
			.withHeader("X-Client-Secret", equalTo(secret)));
		external.server().verify(1,
				getRequestedFor(urlEqualTo("/status")).withHeader(HttpHeaders.HOST, equalTo(host)));
	}

	private static void assertThatNoRequestWentOut() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	private static String detailOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.detail");
	}

}
