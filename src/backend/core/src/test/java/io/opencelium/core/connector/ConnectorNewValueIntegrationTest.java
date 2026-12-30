package io.opencelium.core.connector;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
class ConnectorNewValueIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String OK = "ok";

	private static final String NOT_TESTED = "not-tested";

	private static final String WITHOUT_A_REFERENCE = "green";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorNewValueIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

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
		owner = aMember();
		invoker = uploadTheInvoker(owner);
	}

	@Test
	void readAndListKeepTheResultForANewDescriptionAndShowNotTestedForANewValueWhenAConnectorUsesTheVariable() {
		Made deskUrl = makeVariable("\"" + external.url() + "\"");
		Made team = makeVariable("\"blue\"");
		String connector = makeTestedConnector(owner, invoker, referenceTo(deskUrl), referenceTo(team));
		Map<String, Object> resultOfTheTest = resultInTheRead(connector);

		change(team, FIRST_ETAG, "{\"description\": \"The team of the desk.\"}");
		Map<String, Object> readAfterTheDescription = resultInTheRead(connector);
		Map<String, Object> listAfterTheDescription = resultInTheList(connector);
		change(team, SECOND_ETAG, "{\"value\": \"red\"}");

		assertThat(resultOfTheTest).as("the result of the test").containsEntry("status", OK);
		assertThat(readAfterTheDescription).as("the read after the description").isEqualTo(resultOfTheTest);
		assertThat(listAfterTheDescription).as("the list after the description").isEqualTo(resultOfTheTest);
		assertNotTested("the read after the value", resultInTheRead(connector));
		assertNotTested("the list after the value", resultInTheList(connector));
	}

	@Test
	void readAndListShowNotTestedForEachConnectorWithTheVariableAndForNoOtherWhenTheVariableGetsANewValue() {
		LoggedInUser otherOwner = aMember();
		LoggedInUser viewer = aMember();
		Made team = makeVariable("\"blue\"");
		GlobalVariableRequests.shareWith(mvc, mongo, owner, otherOwner, "execute", team.key());
		String first = makeTestedConnector(owner, invoker, external.url(), "Team " + referenceTo(team));
		String ofTheOtherOwner = makeTestedConnector(otherOwner, uploadTheInvoker(otherOwner), external.url(),
				referenceTo(team));
		String withAnotherVariable = makeTestedConnector(owner, invoker, external.url(),
				referenceTo(makeVariable("\"blue\"")));
		String withoutAReference = makeTestedConnector(owner, invoker, external.url(), WITHOUT_A_REFERENCE);
		ConnectorRequests.shareEach(mvc, mongo, owner, viewer, "view", first, withAnotherVariable, withoutAReference);
		ConnectorRequests.shareEach(mvc, mongo, otherOwner, viewer, "view", ofTheOtherOwner);
		assertThat(GlobalVariableRequests.read(mvc, viewer.sessionJwt(), team.key()))
			.as("the read of the global variable by the viewer").hasStatus(HttpStatus.NOT_FOUND);

		change(team, FIRST_ETAG, "{\"value\": \"red\"}");

		Map<String, String> expected = Map.of(first, NOT_TESTED, ofTheOtherOwner, NOT_TESTED, withAnotherVariable, OK,
				withoutAReference, OK);
		Map<String, String> inTheReads = new HashMap<>();
		expected.keySet().forEach(key -> inTheReads.put(key, (String) resultInTheRead(viewer, key).get("status")));
		assertThat(inTheReads).as("the reads of the viewer").isEqualTo(expected);
		assertThat(statusesIn(ConnectorRequests.list(mvc, viewer.sessionJwt()))).as("the list of the viewer")
			.isEqualTo(expected);
		assertThat(statusesIn(ConnectorRequests.listWithQuery(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				ConnectorRequests.ALL_QUERY)))
			.as("the list of the tenant admin").containsAllEntriesOf(expected);
	}

	@Test
	void readAndListShowTheResultOfTheNextTestWhenItSentTheNewValue() {
		Made team = makeVariable("\"blue\"");
		String connector = makeTestedConnector(owner, invoker, external.url(), referenceTo(team));
		change(team, FIRST_ETAG, "{\"value\": \"red\"}");
		assertNotTested("the read before the next test", resultInTheRead(connector));
		external.server().resetRequests();

		assertThatTheTestIsOk(owner, connector);

		external.server().verify(1, getRequestedFor(urlEqualTo("/status")).withHeader("X-Team", equalTo("red")));
		assertThat(resultInTheRead(connector)).as("the read after the next test").containsEntry("status", OK);
		assertThat(resultInTheList(connector)).as("the list after the next test").containsEntry("status", OK);
	}

	@Test
	void readAndListShowTheResultUntilTheNewValueWhenTheStoredVariableHasNoValueId() {
		Made team = makeVariable("\"blue\"");
		StoredGlobalVariables.removeTheValueId(mongo, team.key());
		String connector = makeTestedConnector(owner, invoker, external.url(), referenceTo(team));
		Map<String, Object> readBefore = resultInTheRead(connector);
		Map<String, Object> listBefore = resultInTheList(connector);

		change(team, FIRST_ETAG, "{\"value\": \"red\"}");

		assertThat(readBefore).as("the read before the value").containsEntry("status", OK);
		assertThat(listBefore).as("the list before the value").containsEntry("status", OK);
		assertNotTested("the read after the value", resultInTheRead(connector));
		assertNotTested("the list after the value", resultInTheList(connector));
	}

	@Test
	void readAndListShowNotTestedOnlyForTheConnectorWithTheNewValueWhenTheStoredResultsHaveNoValueIds() {
		Made team = makeVariable("\"blue\"");
		StoredGlobalVariables.removeTheValueId(mongo, team.key());
		String withTheVariable = makeTestedConnector(owner, invoker, external.url(), referenceTo(team));
		String withoutAReference = makeTestedConnector(owner, invoker, external.url(), WITHOUT_A_REFERENCE);
		StoredConnectors.removeTheValueIds(mongo, withTheVariable);
		StoredConnectors.removeTheValueIds(mongo, withoutAReference);
		assertThat(resultInTheRead(withTheVariable)).as("the read before the new value").containsEntry("status", OK);

		change(team, FIRST_ETAG, "{\"value\": \"red\"}");

		assertThat(resultInTheRead(withoutAReference)).as("the read without a reference").containsEntry("status", OK);
		assertThat(resultInTheList(withoutAReference)).as("the list without a reference").containsEntry("status", OK);
		assertNotTested("the read with the new value", resultInTheRead(withTheVariable));
		assertNotTested("the list with the new value", resultInTheList(withTheVariable));
	}

	private static void assertNotTested(String description, Map<String, Object> result) {
		assertThat(result).as(description)
			.containsEntry("status", NOT_TESTED)
			.containsEntry("testedAt", null)
			.containsEntry("reason", null)
			.containsEntry("statusCode", null);
	}

	private Map<String, Object> resultInTheRead(String connector) {
		return resultInTheRead(owner, connector);
	}

	private Map<String, Object> resultInTheRead(LoggedInUser reader, String connector) {
		MvcTestResult read = ConnectorRequests.read(mvc, reader.sessionJwt(), connector);
		assertThat(read).as("the read of the connector").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(read), "$.test");
	}

	private Map<String, Object> resultInTheList(String connector) {
		Map<String, Map<String, Object>> results = resultsIn(ConnectorRequests.list(mvc, owner.sessionJwt()));
		assertThat(results).as("the results in the list").containsKey(connector);
		return results.get(connector);
	}

	private static Map<String, String> statusesIn(MvcTestResult list) {
		Map<String, String> statuses = new HashMap<>();
		resultsIn(list).forEach((key, result) -> statuses.put(key, (String) result.get("status")));
		return statuses;
	}

	private static Map<String, Map<String, Object>> resultsIn(MvcTestResult list) {
		assertThat(list).as("the list").hasStatusOk();
		List<String> keys = JsonPath.read(LoginRequests.bodyOf(list), "$[*].key");
		List<Map<String, Object>> results = JsonPath.read(LoginRequests.bodyOf(list), "$[*].test");
		assertThat(results).as("the results in the list").hasSameSizeAs(keys);
		Map<String, Map<String, Object>> byKey = new HashMap<>();
		for (int i = 0; i < keys.size(); i++) {
			byKey.put(keys.get(i), results.get(i));
		}
		return byKey;
	}

	private String makeTestedConnector(LoggedInUser connectorOwner, String invokerKey, String url, String team) {
		String connector = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, connectorOwner.sessionJwt(),
				ConnectorRequests.body("Desk " + UUID.randomUUID(), invokerKey,
						Map.of("url", url, "team", team, "apiKey", "Key-" + UUID.randomUUID()))
					.toString()));
		assertThatTheTestIsOk(connectorOwner, connector);
		return connector;
	}

	private void assertThatTheTestIsOk(LoggedInUser tester, String connector) {
		MvcTestResult test = ConnectorRequests.test(mvc, tester.sessionJwt(), connector);
		assertThat(test).as("the test").hasStatusOk();
		assertThat(test).bodyJson().extractingPath("$.status").isEqualTo(OK);
	}

	private String uploadTheInvoker(LoggedInUser user) {
		return InvokerChanges.upload(mvc, user, "status-desk.xml",
				InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"public\"/>")
					.replace("</headers>", "<header name=\"X-Team\">{team}</header></headers>"));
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

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private static String referenceTo(Made variable) {
		return "{#global." + variable.name() + "}";
	}

	private record Made(String key, String name) {

	}

}
