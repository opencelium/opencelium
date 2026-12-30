package io.opencelium.core.dispatch;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.common.transport.ConnectorData;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests.SecretVariable;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OpenedSecrets;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredConnectors;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOfAFailed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The connector owner has `execute` on each secret. The workflow owner has access to no global variable.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunConnectorSecretIntegrationTest {

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunConnectorSecretIntegrationTest.class, () -> dataDir);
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
	RecordedJobMessages jobMessages;

	@Autowired
	EngineKeys engineKeys;

	private final String secret = "Secret-" + UUID.randomUUID();

	private LoggedInUser variableOwner;

	private LoggedInUser connectorOwner;

	private LoggedInUser workflowOwner;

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
	void theThreeOwnersAndAnExternalSystemThatAnswersEachRequest() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(okJson("{}")));
		external.server().stubFor(post(anyUrl()).willReturn(okJson("{\"access_token\": \"token-1\"}")));
		external.server().stubFor(delete(anyUrl()).willReturn(noContent()));
		jobMessages.reset();
		variableOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		connectorOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		workflowOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invoker = InvokerChanges.upload(mvc, connectorOwner, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, ""));
	}

	@Test
	void theExternalSystemGetsTheSecretAndTheJobMessageHasItOnlyAsACiphertextWhenAProtectedItemHasTheReference() {
		String connector = makeConnector(makeSecret(external.url()), external.url());

		Map<String, Object> run = run(makeWorkflow(Map.of("getStatus_1", getStatus(connector))));

		assertCompleted(run);
		assertThatOneRequestHasTheApiKey(secret);
		assertThat(run.toString()).as("the run record").doesNotContain(secret);
		assertThat(Bytes.contains(jobMessages.single(), secret.getBytes(StandardCharsets.UTF_8)))
			.as("the secret in the bytes of the job message").isFalse();
		OpenedJobMessage opened = opened();
		assertThat(OpenedSecrets.ofItems(opened, connector)).isEqualTo(Map.of("apiKey", secret));
		ConnectorData data = opened.message().connectors().get(connector);
		assertThat(data.publicValues()).isEqualTo(Map.of("url", external.url()));
		assertThat(data.acceptedAddresses()).containsExactly(external.url());
	}

	/// The connector has 2 accepted addresses. The node uses only the one that the secret still has.
	@Test
	void theJobMessageHasOnlyTheAcceptedAddressesOfTheSecretWhenTheSecretLosesAnAddressOfTheConnector() {
		SecretVariable variable = makeSecret(external.url(), external.localhostUrl());
		String tokenDesk = InvokerChanges.upload(mvc, connectorOwner, "token-desk.xml",
				InvokerFiles.tokenDesk(external.localhostUrl() + "/oauth/token"));
		String connector = makeConnector(tokenDesk,
				Map.of("url", external.url(), "clientSecret", variable.reference()));
		String workflow = makeWorkflow(Map.of("deleteTickets_1", """
				{ "type": "operation", "connector": "%s", "operation": "deleteTickets", "method": "DELETE",
				  "url": "{url}/tickets", "request": { "header": { "Authorization": "Bearer {adminToken}" } } }
				""".formatted(connector)));
		GlobalVariableRequests.change(mvc, variableOwner, variable.key(),
				"{\"addresses\": [\"" + external.url() + "\"]}");

		assertCompleted(run(workflow));

		external.server().verify(1, deleteRequestedFor(urlEqualTo("/tickets")));
		assertThat(opened().message().connectors().get(connector).acceptedAddresses()).containsExactly(external.url());
	}

	/// The first node has no connector, and it must send nothing.
	@Test
	void readGivesTheSameMessageAtEachNodeAndNoRequestGoesOutWhenTheConnectorsBreakDifferentRules() {
		Map<String, SecretVariable> variables = new LinkedHashMap<>();
		Map<String, String> connectors = new LinkedHashMap<>();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("ping_1", """
				{ "type": "request", "method": "GET", "url": "%s/ping" }
				""".formatted(external.url()));
		for (String alias : List.of("getStatus_1", "getStatus_2", "getStatus_3")) {
			variables.put(alias, makeSecret(external.url()));
			connectors.put(alias, makeConnector(variables.get(alias), external.url()));
			nodes.put(alias, getStatus(connectors.get(alias)));
		}
		String workflow = makeWorkflow(nodes);
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, connectorOwner, "none",
				variables.get("getStatus_1").key());
		StoredConnectors.setField(mongo, connectors.get("getStatus_2"), "tlsCertificateCheck", false);
		StoredConnectors.setField(mongo, connectors.get("getStatus_3"), "proxy",
				new Document("mode", "own").append("url", "http://proxy.acme.com:3128"));

		Map<String, Object> run = run(workflow);

		List<Map<String, Object>> errors = errorsOfAFailed(run);
		assertThat(errors).extracting(error -> error.get("code"), error -> error.get("path"))
			.containsExactlyInAnyOrder(tuple(NOT_USABLE, "/draft/nodes/getStatus_1/connector"),
					tuple(NOT_USABLE, "/draft/nodes/getStatus_2/connector"),
					tuple(NOT_USABLE, "/draft/nodes/getStatus_3/connector"));
		assertThat(errors).allSatisfy(error -> assertThat((String) error.get("message")).contains("apiKey",
				variables.get(error.get("alias")).name()));
		assertThat(errors)
			.extracting(error -> ((String) error.get("message")).replace(variables.get(error.get("alias")).name(), ""))
			.as("the messages without the names").containsOnly(
					((String) errors.getFirst().get("message"))
						.replace(variables.get(errors.getFirst().get("alias")).name(), ""));
		assertThat(run).as("the run record").containsEntry("startedAt", null);
		assertThatNoRequestWentOut();
	}

	@Test
	void readGivesNewAddressAndNoRequestGoesOutUntilTheSecretHasTheAddressAgain() {
		SecretVariable variable = makeSecret(external.url(), external.localhostUrl());
		String workflow = makeWorkflow(
				Map.of("getStatus_1", getStatus(makeConnector(variable, external.url()))));
		GlobalVariableRequests.change(mvc, variableOwner, variable.key(),
				"{\"addresses\": [\"" + external.localhostUrl() + "\"]}");

		assertNewAddress(run(workflow));
		assertThatNoRequestWentOut();

		GlobalVariableRequests.change(mvc, variableOwner, variable.key(),
				"{\"addresses\": [\"" + external.url() + "\"], \"value\": \"" + secret + "\"}");
		assertCompleted(run(workflow));
		assertThatOneRequestHasTheApiKey(secret);
	}

	@Test
	void readGivesNewAddressAndNoRequestGoesOutUntilTheConnectorOwnerAcceptsTheNewHostOfAnotherGlobalVariable() {
		SecretVariable variable = makeSecret(external.url(), external.localhostUrl());
		String urlName = GlobalVariableRequests.aName();
		String url = GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, connectorOwner.sessionJwt(),
				GlobalVariableRequests.body(urlName, "\"" + external.url() + "\"").toString()));
		String connector = makeConnector(variable, "{#global." + urlName + "}");
		String workflow = makeWorkflow(Map.of("getStatus_1", getStatus(connector)));
		GlobalVariableRequests.change(mvc, connectorOwner, url, "{\"value\": \"" + external.localhostUrl() + "\"}");

		assertNewAddress(run(workflow));
		assertThatNoRequestWentOut();

		assertThat(ConnectorRequests.changeValues(mvc, connectorOwner, connector, "{\"acceptAddresses\": true}"))
			.as("the acceptance of the connector owner").hasStatusOk();
		assertCompleted(run(workflow));
		external.server().verify(1, getRequestedFor(urlEqualTo("/status"))
			.withHeader(HttpHeaders.HOST, equalTo(external.localhostUrl().replace("http://", "")))
			.withHeader("X-Api-Key", equalTo(secret)));
	}

	@Test
	void theExternalSystemGetsTheNewSecretWhenTheRunStartsAfterTheChange() {
		SecretVariable variable = makeSecret(external.url());
		String workflow = makeWorkflow(
				Map.of("getStatus_1", getStatus(makeConnector(variable, external.url()))));
		assertCompleted(run(workflow));
		external.server().resetRequests();
		String newSecret = "Secret-" + UUID.randomUUID();
		GlobalVariableRequests.change(mvc, variableOwner, variable.key(), "{\"value\": \"" + newSecret + "\"}");

		assertCompleted(run(workflow));

		assertThatOneRequestHasTheApiKey(newSecret);
	}

	private SecretVariable makeSecret(String... addresses) {
		SecretVariable variable = GlobalVariableRequests.makeASecret(mvc, variableOwner, secret, addresses);
		GlobalVariableRequests.shareWith(mvc, mongo, variableOwner, connectorOwner, "execute", variable.key());
		return variable;
	}

	private String makeConnector(SecretVariable apiKey, String url) {
		return makeConnector(invoker, Map.of("url", url, "apiKey", apiKey.reference()));
	}

	private String makeConnector(String invokerKey, Map<String, String> values) {
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, connectorOwner.sessionJwt(),
				ConnectorRequests.body("Desk " + UUID.randomUUID(), invokerKey, values).toString()));
		ConnectorRequests.shareEach(mvc, mongo, connectorOwner, workflowOwner, "execute", connector);
		return connector;
	}

	private String makeWorkflow(Map<String, String> nodes) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, workflowOwner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).toString()));
	}

	private static String getStatus(String connector) {
		return """
				{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET", "url": "{url}/status",
				  "request": { "header": { "X-Api-Key": "{apiKey}" } } }
				""".formatted(connector);
	}

	private Map<String, Object> run(String workflow) {
		return RunRequests.startAndAwaitTheEnd(mvc, workflowOwner.sessionJwt(), workflow);
	}

	private OpenedJobMessage opened() {
		return new JobMessageOpen(engineKeys).open(jobMessages.single()).orElseThrow();
	}

	private static void assertCompleted(Map<String, Object> run) {
		assertThat(errorsOf(run)).as("the errors of the run").isEmpty();
		assertThat(run).as("the run record").containsEntry("state", "completed");
	}

	private static void assertNewAddress(Map<String, Object> run) {
		assertThat(errorsOfAFailed(run)).extracting(error -> error.get("code"), error -> error.get("path"))
			.containsExactly(tuple("new-address", "/draft/nodes/getStatus_1/url"));
	}

	private static void assertThatOneRequestHasTheApiKey(String apiKey) {
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader("X-Api-Key", equalTo(apiKey)));
	}

	private static void assertThatNoRequestWentOut() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
