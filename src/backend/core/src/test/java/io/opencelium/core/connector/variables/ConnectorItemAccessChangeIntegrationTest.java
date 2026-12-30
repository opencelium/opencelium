package io.opencelium.core.connector.variables;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests.SecretVariable;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOfAFailed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// An editor of the invoker can make a protected item public. Each address, response and job message could then show
/// the secret as a public value.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ConnectorItemAccessChangeIntegrationTest {

	private static final String INVOKER_FILE = "status-desk.xml";

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static final String PUBLIC_API_KEY = "<item name=\"apiKey\" access=\"public\" required=\"true\"/>";

	private static final String PROTECTED_API_KEY = "<item name=\"apiKey\" access=\"protected\" required=\"true\"/>";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorItemAccessChangeIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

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
	void anOwnerWithAnInvokerWhoseApiKeyIsProtected() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invoker = InvokerChanges.upload(mvc, owner, INVOKER_FILE, invokerFile("{url}/status", "public"));
	}

	@Test
	void eachUseOfTheConnectorIsRefusedWithoutTheSecretWhileTheInvokerMakesTheItemPublic() {
		SecretVariable variable = GlobalVariableRequests.makeASecret(mvc, owner, secret, external.url());
		String connector = make(Map.of("url", external.url(), "apiKey", variable.reference()));
		String workflow = makeWorkflow(connector);
		replaceTheInvoker(invokerFile("{url}/status", "public").replace(PROTECTED_API_KEY, PUBLIC_API_KEY));

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);
		MvcTestResult test = test(connector);
		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner, connector, "{\"acceptAddresses\": true}");
		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		assertThat(read).bodyJson().extractingPath("$.values.apiKey").isEqualTo(variable.reference());
		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, NOT_USABLE);
		assertThat(JsonPath.<String>read(LoginRequests.bodyOf(test), "$.detail")).contains("apiKey", variable.name());
		ConnectorRequests.assertRefusesOnlyTheItems(change, NOT_USABLE, "apiKey");
		assertThat(errorsOfAFailed(run)).extracting(error -> error.get("code"), error -> error.get("path"))
			.containsExactly(tuple(NOT_USABLE, "/draft/nodes/getStatus_1/connector"));
		assertShowNoSecret(run, read, test, change);
		assertThatNoRequestWentOut();

		replaceTheInvoker(invokerFile("{url}/status", "public"));
		assertThatTheTestSendsTheSecret(connector);
	}

	/// The answer `new-address` names the address of a request, and the host has the item here.
	@Test
	void noAddressShowsTheSecretWhenTheInvokerMakesTheItemPublicAndUsesItInAHost() {
		SecretVariable variable = GlobalVariableRequests.makeASecret(mvc, owner, secret, external.url());
		String connector = make(Map.of("url", external.url(), "apiKey", variable.reference()));
		String workflow = makeWorkflow(connector);
		replaceTheInvoker(invokerFile("http://{apiKey}.example.com/status", "public").replace(PROTECTED_API_KEY,
				PUBLIC_API_KEY));

		MvcTestResult test = test(connector);
		MvcTestResult change = ConnectorRequests.changeValues(mvc, owner, connector, "{\"acceptAddresses\": true}");
		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);
		Map<String, Object> run = RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);

		LoginRequests.assertProblem(test, HttpStatus.CONFLICT, NOT_USABLE);
		ConnectorRequests.assertRefusesOnlyTheItems(change, NOT_USABLE, "apiKey");
		assertThat(ConnectorRequests.addressesOf(read)).containsExactly(external.url());
		assertThat(errorsOfAFailed(run)).extracting(error -> error.get("code")).containsExactly(NOT_USABLE);
		assertShowNoSecret(run, test, change, read);
	}

	/// Each other text can hold a credential, also beside a reference, so the read still shows the mask in its place.
	@Test
	void readShowsOnlyTheReferenceOfAnItemWhenTheInvokerProtectsTheItemLater() {
		String reference = "{#global." + GlobalVariableRequests.makeWithANewName(mvc, owner, "\"blue\"") + "}";
		Map<String, String> values = Map.of("url", external.url(), "apiKey", "Key-" + UUID.randomUUID());
		String withAReference = make(with(values, reference));
		List<String> withAnotherText = Stream.of("blue", "Key " + reference, reference + reference)
			.map(text -> make(with(values, text)))
			.toList();
		replaceTheInvoker(invokerFile("{url}/status", "protected"));

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), withAReference);

		assertThat(withAnotherText).allSatisfy(
				connector -> assertThat(ConnectorRequests.read(mvc, owner.sessionJwt(), connector)).bodyJson()
					.extractingPath("$.values.team").isEqualTo("****"));
		assertThat(read).bodyJson().extractingPath("$.values.team").isEqualTo(reference);
		LoginRequests.assertProblem(test(withAReference), HttpStatus.CONFLICT, NOT_USABLE);
		assertThatNoRequestWentOut();
	}

	private static String invokerFile(String url, String accessOfTeam) {
		return InvokerFiles.statusDesk(url, true, "<item name=\"team\" access=\"%s\"/>".formatted(accessOfTeam));
	}

	private void replaceTheInvoker(String file) {
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile(INVOKER_FILE, file))))
			.as("the replaced invoker").containsExactly(invoker);
	}

	private String make(Map<String, String> values) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk " + UUID.randomUUID(), invoker, values).toString()));
	}

	private static Map<String, String> with(Map<String, String> values, String team) {
		return Map.of("url", values.get("url"), "apiKey", values.get("apiKey"), "team", team);
	}

	private String makeWorkflow(String connector) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNode("getStatus_1", """
						{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET",
						  "url": "{url}/status", "request": { "header": { "X-Api-Key": "{apiKey}" } } }
						""".formatted(connector)).toString()));
	}

	private MvcTestResult test(String connector) {
		return ConnectorRequests.test(mvc, owner.sessionJwt(), connector);
	}

	private void assertThatTheTestSendsTheSecret(String connector) {
		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader("X-Api-Key", equalTo(secret)));
	}

	/// A host has only lower-case letters.
	private void assertShowNoSecret(Map<String, Object> run, MvcTestResult... responses) {
		assertThat(run.toString()).as("the run record").doesNotContainIgnoringCase(secret);
		assertThat(List.of(responses)).allSatisfy(response -> assertThat(LoginRequests.bodyOf(response))
			.as("the response").doesNotContainIgnoringCase(secret));
	}

	private static void assertThatNoRequestWentOut() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

}
