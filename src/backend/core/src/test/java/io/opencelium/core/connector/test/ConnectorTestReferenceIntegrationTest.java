package io.opencelium.core.connector.test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

import io.opencelium.common.secret.SecretProvider;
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
import io.opencelium.core.testsupport.StoredGlobalVariables;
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
class ConnectorTestReferenceIntegrationTest {

	private static final String INVOKER_FILE = "status-desk.xml";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static FakeExternalSystem external;

	private enum Unusable {

		EMPTY_TEXT,

		NULL,

		OBJECT,

		LIST,

		NUMBER_WITH_MORE_THAN_1000_DIGITS,

		WORKFLOW_LIMIT

	}

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestReferenceIntegrationTest.class, () -> dataDir);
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

	private final String apiKey = "Key-" + UUID.randomUUID();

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
	void anOwnerWithAnInvokerAndAnExternalSystemThatAnswers200() {
		external.server().resetAll();
		external.server().stubFor(get(anyUrl()).willReturn(ok()));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		invoker = InvokerChanges.upload(mvc, owner, INVOKER_FILE, invokerFile(true, ""));
	}

	@Test
	void connectorTestSendsTheValuesWithTheTextAroundThemWhenPublicItemsHaveReferences() {
		String deskUrl = makeVariable(json(external.url())).name();
		String team = makeVariable("\"blue\"").name();
		String connector = makeConnector(referenceTo(deskUrl) + "/api", "Team " + referenceTo(team) + " & more");

		MvcTestResult test = test(connector);

		assertThatTheTestIsOk(test);
		external.server().verify(1, getRequestedFor(urlEqualTo("/api/status"))
			.withHeader("X-Team", equalTo("Team blue & more"))
			.withHeader("X-Api-Key", equalTo(apiKey)));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			"{#global.other} {url} {apiKey}" | {#global.other} {url} {apiKey}
			8443                             | 8443
			1e3                              | 1000
			-1.5                             | -1.5
			true                             | true
			false                            | false
			""")
	void connectorTestSendsTheTextOfTheValueAndReplacesNothingInItWhenTheValueIsATextANumberOrATruthValue(
			String valueJson, String text) {
		String connector = makeConnector(external.url(), referenceTo(makeVariable(valueJson).name()));

		MvcTestResult test = test(connector);

		assertThatTheTestIsOk(test);
		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader("X-Team", equalTo(text)));
	}

	@Test
	void readShowsTheReferenceAndNotTheValueWhenAConnectorTestSentTheValue() {
		String url = referenceTo(makeVariable(json(external.url() + "/tenant-7")).name());
		String connector = makeConnector(url, "blue");
		assertThatTheTestIsOk(test(connector));
		external.server().verify(1, getRequestedFor(urlEqualTo("/tenant-7/status")));

		MvcTestResult read = ConnectorRequests.read(mvc, owner.sessionJwt(), connector);

		assertThat(read).as("the read after the test").hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.values.url").isEqualTo(url);
		assertThat(LoginRequests.bodyOf(read)).as("the value of the global variable").doesNotContain("tenant-7");
	}

	/// The new host is the same server, so a request that core sends by mistake arrives there.
	@Test
	void connectorTestSendsNoRequestUntilTheOwnerAcceptsTheAddressWhenTheGlobalVariableHasANewHost() {
		Made deskUrl = makeVariable(json(external.url()));
		String connector = makeConnector(referenceTo(deskUrl.name()), "blue");
		change(deskUrl, json(external.localhostUrl()));

		MvcTestResult refused = test(connector);

		LoginRequests.assertProblem(refused, HttpStatus.CONFLICT, "new-address");
		assertThat(refused).bodyJson().extractingPath("$.address").isEqualTo(external.localhostUrl());
		assertThatNoRequestWentOut();

		assertThat(ConnectorRequests.changeValues(mvc, owner.sessionJwt(), connector, FIRST_ETAG,
				"{\"acceptAddresses\": true}"))
			.as("the acceptance of the owner").hasStatusOk();
		assertThatTheTestIsOk(test(connector));
		external.server().verify(1, getRequestedFor(urlEqualTo("/status"))
			.withHeader(HttpHeaders.HOST, equalTo(external.localhostUrl().replace("http://", "")))
			.withHeader("X-Api-Key", equalTo(apiKey)));
	}

	@ParameterizedTest
	@EnumSource
	void connectorTestGivesTheMessageForADeletedGlobalVariableWhenAnotherRuleOfAReferenceIsBroken(Unusable state) {
		Made deleted = makeVariable("\"blue\"");
		Made unusable = makeVariable("\"blue\"");
		String withTheDeleted = makeConnector(external.url(), referenceTo(deleted.name()));
		String withTheUnusable = makeConnector(external.url(), referenceTo(unusable.name()));
		StoredGlobalVariables.remove(mongo, deleted.key());
		makeUnusable(unusable, state);

		MvcTestResult forTheDeleted = test(withTheDeleted);
		MvcTestResult forTheUnusable = test(withTheUnusable);

		LoginRequests.assertProblem(forTheDeleted, HttpStatus.CONFLICT, NOT_USABLE);
		assertThat(detailOf(forTheDeleted)).as("the message").contains("team", deleted.name());
		LoginRequests.assertProblem(forTheUnusable, HttpStatus.CONFLICT, NOT_USABLE);
		assertThat(detailOf(forTheUnusable).replace(unusable.name(), "NAME"))
			.isEqualTo(detailOf(forTheDeleted).replace(deleted.name(), "NAME"));
		assertThatNoRequestWentOut();
	}

	@Test
	void connectorTestGivesTheReferenceErrorAfterNoTestOperationAndBeforeValuesMissingWhenEachOfThemApplies() {
		Made team = makeVariable("\"blue\"");
		String connector = makeConnector(external.url(), referenceTo(team.name()));
		StoredGlobalVariables.remove(mongo, team.key());
		String itemWithoutAValue = "<item name=\"region\" access=\"public\" required=\"true\"/>";

		replaceTheInvoker(invokerFile(false, itemWithoutAValue));
		LoginRequests.assertProblem(test(connector), HttpStatus.CONFLICT, "no-test-operation");

		replaceTheInvoker(invokerFile(true, itemWithoutAValue));
		LoginRequests.assertProblem(test(connector), HttpStatus.CONFLICT, NOT_USABLE);
		assertThatNoRequestWentOut();
	}

	/// 20 references to 60,000 characters are more than the 1 MB of a request, and the stored text is short.
	@Test
	void connectorTestGivesIncorrectValueAndSendsNoRequestWhenTheFilledValuesAreAboveTheLimitOfARequest() {
		String reference = referenceTo(makeVariable(json("x".repeat(60_000))).name());
		String connector = makeConnector(external.url(), reference.repeat(20));

		MvcTestResult test = test(connector);

		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("down");
		assertThat(test).bodyJson().extractingPath("$.reason").isEqualTo("incorrect-value");
		assertThatNoRequestWentOut();
	}

	private static String invokerFile(boolean testOperation, String moreItems) {
		return InvokerFiles
			.statusDesk("{url}/status", testOperation, "<item name=\"team\" access=\"public\"/>" + moreItems)
			.replace("</headers>", "<header name=\"X-Team\">{team}</header></headers>");
	}

	private void replaceTheInvoker(String file) {
		assertThat(InvokerRequests.keysOf(InvokerRequests.uploadWithReplace(mvc, owner.sessionJwt(),
				InvokerRequests.xmlFile(INVOKER_FILE, file))))
			.as("the replaced invoker").containsExactly(invoker);
	}

	private Made makeVariable(String valueJson) {
		String name = GlobalVariableRequests.aName();
		return new Made(GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(name, valueJson).toString())), name);
	}

	private void change(Made variable, String valueJson) {
		assertThat(GlobalVariableRequests.change(mvc, owner.sessionJwt(), variable.key(), FIRST_ETAG,
				"{\"value\": " + valueJson + "}"))
			.as("the change of the global variable").hasStatusOk();
	}

	/// The API must refuse a workflow limit for a global variable that a connector uses, so the test writes it into the
	/// database.
	private void makeUnusable(Made variable, Unusable state) {
		switch (state) {
			case EMPTY_TEXT -> change(variable, "\"\"");
			case NULL -> change(variable, "null");
			case OBJECT -> change(variable, "{\"team\": \"blue\"}");
			case LIST -> change(variable, "[\"blue\"]");
			case NUMBER_WITH_MORE_THAN_1000_DIGITS -> change(variable, "1E+2000");
			case WORKFLOW_LIMIT -> new StoredGlobalVariables(mongo, tenantRunner, secrets).setField(variable.key(),
					"workflows", List.of("workflow-1"));
		}
	}

	private String makeConnector(String url, String team) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk " + UUID.randomUUID(), invoker, Map.of("url", url, "team", team, "apiKey", apiKey))
			.toString()));
	}

	private MvcTestResult test(String connector) {
		return ConnectorRequests.test(mvc, owner.sessionJwt(), connector);
	}

	private static void assertThatTheTestIsOk(MvcTestResult test) {
		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo("ok");
	}

	private static void assertThatNoRequestWentOut() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	private static String detailOf(MvcTestResult response) {
		return JsonPath.read(LoginRequests.bodyOf(response), "$.detail");
	}

	private static String referenceTo(String name) {
		return "{#global." + name + "}";
	}

	private static String json(String text) {
		return "\"" + text + "\"";
	}

	private record Made(String key, String name) {

	}

}
