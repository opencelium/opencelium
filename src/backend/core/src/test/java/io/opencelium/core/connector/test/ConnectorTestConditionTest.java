package io.opencelium.core.connector.test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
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
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.assertion.InvokerFileAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A connector test reads the error conditions of the response of its test operation, and it sends the test operation
 * with a body of each body kind of the invoker format.
 * <p>
 * When an error condition of the response that applies to a {@code 2XX} status code applies, the result is
 * {@code down} with the reason {@code error-condition} and the status code, and the read shows it. No response and no
 * log line holds a value of the body of the answer. A path {@code body.$} reads only a JSON body, so a JSON null, a
 * missing field, an XML body and a body with a JSON media type that is no JSON give {@code ok}. A path
 * {@code header.$} reads the headers with names that are not case-sensitive, and a {@code contains} without a path
 * examines the full body, also of a text body. The message of the result names the path of the condition, also a value
 * in a filter of the path, but no log line holds that value, also not at the level TRACE of Spring. A status code
 * outside {@code 2XX} gives its own reason first: 401 gives {@code auth-failed} with {@code status-code}, also when an
 * error condition would apply. A refusal rule of the invoker does not change the result.
 * <p>
 * A test operation with a body of each kind, JSON with a nested object and an indexed array, GraphQL, XML, form,
 * multipart and text, gives {@code ok} against a {@code 200} answer, and the external system gets the body with its
 * media type as the header {@code Content-Type}. A protected value in a body reaches the external system, but no
 * response and no log line holds it.
 * <p>
 * The external system is a WireMock server on {@code 127.0.0.1}. The invoker of each test has the items {@code url},
 * {@code apiKey} (protected) and {@code team}, and its test operation {@code checkStatus} sends <code>{url}/status</code>
 * with the header <code>X-Api-Key: {apiKey}</code>. Each connector has the URL of the external system as {@code url}, a
 * protected value that occurs in no other place as {@code apiKey}, and {@value #TEAM} as {@code team}. A test of the
 * results of a condition that does not apply first shows, with the same connector, that the condition applies to a
 * response with the value.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ConnectorTestConditionTest {

	private static final String FILE_NAME = "condition-desk.xml";

	private static final String STATUS_PATH = "/status";

	private static final String TEST = "$.test";

	private static final String TEAM = "blue";

	private static final String SPRING = "org.springframework";

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String JSON_TYPE = "application/json";

	/**
	 * The invoker file of the tests: {@code %1$s} is the method of the test operation, {@code %2$s} its body or an empty
	 * text, and {@code %3$s} its responses.
	 */
	private static final String DESK = """
			<invoker formatVersion="1">
			  <name>Condition Desk</name>
			  <config>
			    <item name="url" access="public" required="true"/>
			    <item name="apiKey" access="protected" required="true"/>
			    <item name="team" access="public" required="true"/>
			  </config>
			  <operations test="checkStatus">
			    <operation id="checkStatus" name="Check the status">
			      <request method="%1$s" url="{url}/status">
			        <headers>
			          <header name="X-Api-Key">{apiKey}</header>
			        </headers>
			%2$s
			      </request>
			      <responses>
			%3$s
			      </responses>
			    </operation>
			  </operations>
			</invoker>
			""";

	/** The response 200 is an error when its body has a value at {@code error}. */
	private static final String ERROR_EXISTS = """
			        <response status="200">
			          <errorIf path="body.$.error" exists="true"/>
			        </response>""";

	/** The response 200 is an error when its body has an error of the user, whose name takes the place of {@code %s}. */
	private static final String USER_ERROR_EXISTS = """
			        <response status="200">
			          <errorIf path="body.$.errors[?(@.user == '%s')].code" exists="true"/>
			        </response>""";

	/** The response 200 is an error when its header {@code X-Desk-State} is {@code locked}. */
	private static final String STATE_EQUALS = """
			        <response status="200">
			          <errorIf path="header.$['X-Desk-State']" equals="locked"/>
			        </response>""";

	/** The response 200 is an error when its full body holds {@code maintenance}. */
	private static final String MAINTENANCE_CONTAINS = """
			        <response status="200">
			          <errorIf contains="maintenance"/>
			        </response>""";

	/** The response {@code default} applies to each status code, and it is an error when its body holds the text. */
	private static final String DEFAULT_LOCKED_CONTAINS = """
			        <response status="default">
			          <errorIf contains="locked"/>
			        </response>""";

	private static final String OK_RESPONSE = """
			        <response status="200"/>""";

	private static final String JSON_BODY = """
			        <body contentType="application/json">
			          <field name="subject" type="string">Status of {team}</field>
			          <field name="token" type="string">{apiKey}</field>
			          <field name="priority" type="integer">3</field>
			          <field name="customer" type="object">
			            <field name="name" type="string">Blue Desk</field>
			            <field name="address" type="object">
			              <field name="city" type="string">Berlin</field>
			            </field>
			            <field name="phone" type="string"/>
			          </field>
			          <field name="tags" type="array">
			            <field index="0" type="string">first</field>
			            <field index="1" type="object">
			              <field name="code" type="integer">7</field>
			            </field>
			            <items type="string"/>
			          </field>
			        </body>""";

	private static final String GRAPHQL_QUERY = "query { status(team: $team) { state } }";

	private static final String GRAPHQL_BODY = """
			        <body contentType="application/json" graphql="true">
			          <field name="query" type="string" required="true">%s</field>
			          <field name="variables" type="object">
			            <field name="team" type="string">{team}</field>
			          </field>
			        </body>""".formatted(GRAPHQL_QUERY);

	private static final String XML_BODY = """
			        <body contentType="application/xml">
			          <field name="statusRequest" type="object">
			            <field name="@xmlns:d" type="string">urn:example:desk</field>
			            <field name="@team" type="string">{team}</field>
			            <field name="d:scope" type="string">all</field>
			            <field name="note" type="object">
			              <field name="@lang" type="string">en</field>
			              <field name="#text" type="string">Check &amp; report</field>
			            </field>
			            <field name="owner" type="string"/>
			          </field>
			        </body>""";

	private static final String FORM_BODY = """
			        <body contentType="application/x-www-form-urlencoded">
			          <field name="team" type="string">{team}</field>
			          <field name="note" type="string">a b&amp;c=d</field>
			          <field name="limit" type="integer">50</field>
			          <field name="empty" type="string"/>
			        </body>""";

	private static final String MULTIPART_BODY = """
			        <body contentType="multipart/form-data">
			          <field name="comment" type="string">Status of {team}</field>
			          <field name="report" type="string" format="binary">first line</field>
			          <field name="skipped" type="string"/>
			        </body>""";

	private static final String TEXT_BODY = """
			        <body contentType="text/plain"/>""";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static FakeExternalSystem externalSystem;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ConnectorTestConditionTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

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

	/** The body of the answer also has a value that occurs in no other place. */
	@Test
	void connectorTestGivesDownWithErrorConditionAndTheStatusCodeWhenAnExistsConditionFindsTheErrorFieldOfAJsonBody(
			CapturedOutput output) {
		Connector connector = aConnectorOf(desk("GET", "", ERROR_EXISTS));
		String bodyValue = "Body-" + UUID.randomUUID();
		answer(200, JSON_TYPE, "{\"error\": \"locked\", \"detail\": \"" + bodyValue + "\"}");

		MvcTestResult test = test(connector);

		assertResult("the test", resultAt(test, "$"), "down", "error-condition", 200);
		assertResult("the read", resultAt(read(connector), TEST), "down", "error-condition", 200);
		assertNoResponseAndNoLogHolds(bodyValue, connector, test, output);
	}

	/**
	 * Spring writes the body of each response to its log at the level TRACE. The user in the filter occurs in the
	 * invoker file, in the answer and in the message of the result, and in no other place.
	 */
	@Test
	void theLogHasNoValueOfAFilterWhenTheMessageOfTheTestNamesThePathAndTheLoggerOfSpringIsAtTrace(
			CapturedOutput output) {
		String user = "User-" + UUID.randomUUID();
		LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
		logging.setLogLevel(SPRING, LogLevel.TRACE);
		try {
			Connector connector = aConnectorOf(desk("GET", "", USER_ERROR_EXISTS.formatted(user)));
			answer(200, JSON_TYPE, "{\"errors\": [{\"user\": \"" + user + "\", \"code\": 7}]}");

			Map<String, Object> test = resultAt(test(connector), "$");
			Map<String, Object> read = resultAt(read(connector), TEST);
			MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());

			assertResult("the test", test, "down", "error-condition", 200);
			assertThat((String) test.get("message")).as("the message of the test").contains(user);
			assertThat((String) read.get("message")).as("the message of the read").contains(user);
			assertThat(LoginRequests.bodyOf(list)).as("the body of the list").contains(user);
		}
		finally {
			// The log level belongs to the JVM, so it must not stay for the next test.
			logging.setLogLevel(SPRING, null);
		}
		assertThat(output.getAll().lines()).as("the log lines of Spring for the body of the test")
			.anyMatch(line -> line.contains(" TRACE ") && line.contains("Writing [ConnectorTestResponse"));
		assertThat(output.getAll()).as("the log").doesNotContain(user);
	}

	/**
	 * The answer has a JSON media type, but its body is no JSON, so the body path finds no value. The body has a value
	 * that occurs in no other place.
	 */
	@Test
	void connectorTestGivesOkAndShowsNoBodyValueWhenTheBodyOfAnAnswerWithAJsonMediaTypeIsNotJson(
			CapturedOutput output) {
		Connector connector = aConnectorOf(desk("GET", "", ERROR_EXISTS));
		assertTheConditionApplies(connector, 200, JSON_TYPE, "{\"error\": \"locked\"}");
		String bodyValue = "Body-" + UUID.randomUUID();
		answer(200, JSON_TYPE, "error: " + bodyValue + " (no JSON)");

		MvcTestResult test = test(connector);

		assertResult("the test", resultAt(test, "$"), "ok", null, 200);
		assertNoResponseAndNoLogHolds(bodyValue, connector, test, output);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"error\": null}", "{\"state\": \"open\"}" })
	void connectorTestGivesOkWhenTheErrorFieldOfAnExistsConditionIsNullOrMissing(String body) {
		Connector connector = aConnectorOf(desk("GET", "", ERROR_EXISTS));
		assertTheConditionApplies(connector, 200, JSON_TYPE, "{\"error\": \"locked\"}");
		answer(200, JSON_TYPE, body);

		MvcTestResult test = test(connector);

		assertResult("the test", resultAt(test, "$"), "ok", null, 200);
	}

	/** The external system sends the header name in lower case. */
	@Test
	void connectorTestGivesDownWithErrorConditionWhenAHeaderOfTheResponseEqualsTheTextOfAnEqualsCondition() {
		Connector connector = aConnectorOf(desk("GET", "", STATE_EQUALS));
		externalSystem.server().stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(200).withHeader("x-desk-state", "locked")));

		MvcTestResult test = test(connector);

		assertResult("the test", resultAt(test, "$"), "down", "error-condition", 200);
	}

	@Test
	void connectorTestGivesDownWithErrorConditionWhenATextBodyHoldsTheTextOfAContainsWithoutAPath() {
		Connector connector = aConnectorOf(desk("GET", "", MAINTENANCE_CONTAINS));
		answer(200, "text/plain", "The desk is in maintenance until noon.");

		MvcTestResult test = test(connector);

		assertResult("the test", resultAt(test, "$"), "down", "error-condition", 200);
	}

	/** The XML body has an element with the name of the path, but a body path reads only a JSON body. */
	@Test
	void connectorTestGivesOkWhenTheBodyOfTheResponseIsXmlAndAnExistsConditionHasABodyPath() {
		Connector connector = aConnectorOf(desk("GET", "", ERROR_EXISTS));
		assertTheConditionApplies(connector, 200, JSON_TYPE, "{\"error\": \"locked\"}");
		answer(200, "application/xml", "<status><error>locked</error></status>");

		MvcTestResult test = test(connector);

		assertResult("the test", resultAt(test, "$"), "ok", null, 200);
	}

	/** The response {@code default} applies to 401 too, and the body holds the text of its condition. */
	@Test
	void connectorTestGivesAuthFailedWithTheReasonStatusCodeWhenTheResponseIs401AndAnErrorConditionWouldApply() {
		Connector connector = aConnectorOf(desk("GET", "", DEFAULT_LOCKED_CONTAINS));
		assertTheConditionApplies(connector, 200, "text/plain", "The desk is locked.");
		answer(401, "text/plain", "The desk is locked.");

		MvcTestResult test = test(connector);

		assertResult("the test", resultAt(test, "$"), "auth-failed", "status-code", 401);
		assertResult("the read", resultAt(read(connector), TEST), "auth-failed", "status-code", 401);
	}

	@Test
	void connectorTestGivesOkWhenOnlyARefusalRuleFindsItsTextInTheResponse() {
		Connector connector = aConnectorOf(InvokerFiles.withRefusalRules(desk("GET", "", OK_RESPONSE),
				"<response status=\"200\" contains=\"THROTTLED\"/>"));
		answer(200, JSON_TYPE, "{\"state\": \"THROTTLED\"}");

		MvcTestResult test = test(connector);

		assertResult("the test", resultAt(test, "$"), "ok", null, 200);
		assertResult("the read", resultAt(read(connector), TEST), "ok", null, 200);
	}

	@Test
	void connectorTestGivesTheSameResultAndMessageWhenARefusalRuleAppliesToAnError() {
		Connector withoutARule = aConnectorOf(desk("GET", "", OK_RESPONSE));
		Connector withARule = aConnectorOf(
				InvokerFiles.withRefusalRules(desk("GET", "", OK_RESPONSE), "<response status=\"503\"/>"));
		answer(503, JSON_TYPE, "{}");

		Map<String, Object> expected = resultAt(test(withoutARule), "$");
		Map<String, Object> result = resultAt(test(withARule), "$");

		assertResult("the test", result, "down", "status-code", 503);
		assertThat(result.get("message")).as("the message").isEqualTo(expected.get("message"));
	}

	/**
	 * {@code phone} has no default value, and the array has a scalar {@code items}, so the body has neither a phone nor a
	 * third element. The protected value is the default value of {@code token}.
	 */
	@Test
	void connectorTestGivesOkAndSendsTheJsonBodyWithANestedObjectAndAnIndexedArrayWhenTheTestOperationHasAJsonBody(
			CapturedOutput output) {
		Connector connector = aConnectorOf(desk("POST", JSON_BODY, OK_RESPONSE));
		answer(200, JSON_TYPE, "{}");

		Sent sent = sentTest(connector);

		assertThat(mediaTypeOf(sent.request())).as("the media type of the request").isEqualTo(JSON_TYPE);
		assertThat(jsonOf(sent.request().getBodyAsString())).as("the body of the request").isEqualTo(jsonOf("""
				{"subject": "Status of blue", "token": "%s", "priority": 3,
				 "customer": {"name": "Blue Desk", "address": {"city": "Berlin"}},
				 "tags": ["first", {"code": 7}]}""".formatted(connector.apiKey())));
		assertNoResponseAndNoLogHolds(connector.apiKey(), connector, sent.test(), output);
	}

	/** The braces of the query are GraphQL, and no placeholder. */
	@Test
	void connectorTestGivesOkAndSendsTheQueryAsItIsAndTheVariablesWhenTheTestOperationHasAGraphqlBody() {
		Connector connector = aConnectorOf(desk("POST", GRAPHQL_BODY, OK_RESPONSE));
		answer(200, JSON_TYPE, "{\"data\": {}}");

		Sent sent = sentTest(connector);

		assertThat(mediaTypeOf(sent.request())).as("the media type of the request").isEqualTo(JSON_TYPE);
		assertThat(jsonOf(sent.request().getBodyAsString())).as("the body of the request")
			.isEqualTo(jsonOf("{\"query\": \"" + GRAPHQL_QUERY + "\", \"variables\": {\"team\": \"" + TEAM + "\"}}"));
	}

	/** {@code owner} has no default value, so the document has no element {@code owner}. */
	@Test
	void connectorTestGivesOkAndSendsTheXmlDocumentWhenTheTestOperationHasAnXmlBody() {
		Connector connector = aConnectorOf(desk("POST", XML_BODY, OK_RESPONSE));
		answer(200, JSON_TYPE, "{}");

		Sent sent = sentTest(connector);

		assertThat(mediaTypeOf(sent.request())).as("the media type of the request").isEqualTo("application/xml");
		Element root = InvokerFileAssertions.document(sent.request().getBody()).getDocumentElement();
		List<Element> children = childElementsOf(root);
		assertThat(root.getTagName()).as("the root element").isEqualTo("statusRequest");
		assertThat(root.getAttribute("xmlns:d")).as("the namespace d").isEqualTo("urn:example:desk");
		assertThat(root.getAttribute("team")).as("the attribute team").isEqualTo(TEAM);
		assertThat(children).as("the child elements of the root").extracting(Element::getTagName)
			.containsExactly("d:scope", "note");
		assertThat(children.get(0).getTextContent()).as("the text of d:scope").isEqualTo("all");
		assertThat(children.get(1).getAttribute("lang")).as("the attribute lang of note").isEqualTo("en");
		assertThat(children.get(1).getTextContent()).as("the text of note").isEqualTo("Check & report");
	}

	/** {@code empty} has no default value, so the body has no pair for it. */
	@Test
	void connectorTestGivesOkAndSendsThePairsInFileOrderWhenTheTestOperationHasAFormBody() {
		Connector connector = aConnectorOf(desk("POST", FORM_BODY, OK_RESPONSE));
		answer(200, JSON_TYPE, "{}");

		Sent sent = sentTest(connector);

		assertThat(mediaTypeOf(sent.request())).as("the media type of the request")
			.isEqualTo("application/x-www-form-urlencoded");
		assertThat(decodedPairsOf(sent.request().getBodyAsString())).as("the pairs of the body")
			.containsExactly("team=" + TEAM, "note=a b&c=d", "limit=50");
	}

	/** {@code skipped} has no default value, so the body has no part for it. */
	@Test
	void connectorTestGivesOkAndSendsTheTextPartAndTheFilePartWhenTheTestOperationHasAMultipartBody() {
		Connector connector = aConnectorOf(desk("POST", MULTIPART_BODY, OK_RESPONSE));
		answer(200, JSON_TYPE, "{}");

		Sent sent = sentTest(connector);

		assertThat(mediaTypeOf(sent.request())).as("the media type of the request").isEqualTo("multipart/form-data");
		assertThat(sent.request().getParts()).as("the parts of the request").isNotNull();
		List<Request.Part> parts = new ArrayList<>(sent.request().getParts());
		assertThat(parts).as("the parts of the request").extracting(Request.Part::getName)
			.containsExactly("comment", "report");
		assertThat(parts.get(0).getBody().asString()).as("the value of comment").isEqualTo("Status of " + TEAM);
		assertThat(parts.get(0).getFileName()).as("the file name of comment").isNull();
		assertThat(parts.get(1).getBody().asString()).as("the content of report").isEqualTo("first line");
		assertThat(parts.get(1).getFileName()).as("the file name of report").isEqualTo("report");
		HttpHeader partType = parts.get(1).getHeader(CONTENT_TYPE);
		assertThat(partType.isPresent() ? partType.firstValue() : null).as("the content type of report")
			.isEqualTo("application/octet-stream");
	}

	@Test
	void connectorTestGivesOkAndSendsAnEmptyBodyWithTheMediaTypeWhenTheTestOperationHasATextBody() {
		Connector connector = aConnectorOf(desk("POST", TEXT_BODY, OK_RESPONSE));
		answer(200, JSON_TYPE, "{}");

		Sent sent = sentTest(connector);

		assertThat(mediaTypeOf(sent.request())).as("the media type of the request").isEqualTo("text/plain");
		assertThat(sent.request().getBodyAsString()).as("the body of the request").isEmpty();
	}

	/** The invoker file with the method, the body and the responses of the test operation. */
	private static String desk(String method, String body, String responses) {
		return DESK.formatted(method, body, responses);
	}

	/** The external system answers each request with the status code, the header {@code Content-Type} and the body. */
	private static void answer(int statusCode, String contentType, String body) {
		externalSystem.server().stubFor(any(urlPathEqualTo(STATUS_PATH))
			.willReturn(aResponse().withStatus(statusCode).withHeader(CONTENT_TYPE, contentType).withBody(body)));
	}

	/**
	 * The test of the connector against the answer gives {@code down} with {@code error-condition}: the condition of
	 * the invoker applies. The external system then forgets the answer and the request.
	 */
	private void assertTheConditionApplies(Connector connector, int statusCode, String contentType, String body) {
		answer(statusCode, contentType, body);
		assertResult("the test where the condition applies", resultAt(test(connector), "$"), "down", "error-condition",
				statusCode);
		externalSystem.server().resetAll();
	}

	/** The test, which must give {@code ok} with 200, and the 1 request of the test at the external system. */
	private Sent sentTest(Connector connector) {
		MvcTestResult test = test(connector);
		assertResult("the test", resultAt(test, "$"), "ok", null, 200);
		List<LoggedRequest> requests = externalSystem.server().findAll(postRequestedFor(urlPathEqualTo(STATUS_PATH)));
		assertThat(requests).as("the requests of the test").hasSize(1);
		return new Sent(test, requests.get(0));
	}

	/** The body of the test, of the read and of the list of the owner, and the log, do not hold the value. */
	private void assertNoResponseAndNoLogHolds(String value, Connector connector, MvcTestResult test,
			CapturedOutput output) {
		MvcTestResult list = ConnectorRequests.list(mvc, connector.owner().sessionJwt());
		Map<String, MvcTestResult> responses = Map.of("the test", test, "the read", read(connector), "the list", list);
		responses.forEach((name, response) -> assertThat(LoginRequests.bodyOf(response)).as("the body of %s", name)
			.doesNotContain(value));
		assertThat(output.getAll()).as("the log").doesNotContain(value);
	}

	private static void assertResult(String description, Map<String, Object> result, String status, String reason,
			Integer statusCode) {
		assertThat(result).as("the result of %s", description)
			.containsEntry("status", status)
			.containsEntry("reason", reason)
			.containsEntry("statusCode", statusCode);
		assertThat(result.get("testedAt")).as("testedAt of %s", description).isInstanceOf(String.class);
	}

	/** The JSON object at the path of the body of a response with the status code 200. */
	private static Map<String, Object> resultAt(MvcTestResult response, String path) {
		assertThat(response).as("the response").hasStatusOk();
		Object result = JsonPath.read(LoginRequests.bodyOf(response), path);
		assertThat(result).as("the result at %s", path).isInstanceOf(Map.class);
		@SuppressWarnings("unchecked")
		Map<String, Object> map = (Map<String, Object>) result;
		return map;
	}

	/** The media type of the header {@code Content-Type} of the request, in lower case and without parameters. */
	private static String mediaTypeOf(LoggedRequest request) {
		String contentType = request.getHeader(CONTENT_TYPE);
		assertThat(contentType).as("the header Content-Type of the request").isNotNull();
		return contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
	}

	private static JsonNode jsonOf(String text) {
		return JSON.readTree(text);
	}

	/** Each pair of a form body as {@code name=value}, with the name and the value decoded in UTF-8. */
	private static List<String> decodedPairsOf(String text) {
		return Stream.of(text.split("&"))
			.map(pair -> pair.split("=", 2))
			.map(parts -> URLDecoder.decode(parts[0], StandardCharsets.UTF_8) + "="
					+ URLDecoder.decode(parts.length == 2 ? parts[1] : "", StandardCharsets.UTF_8))
			.toList();
	}

	private static List<Element> childElementsOf(Element element) {
		List<Element> children = new ArrayList<>();
		for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
			if (child instanceof Element childElement) {
				children.add(childElement);
			}
		}
		return children;
	}

	/**
	 * A new OpenCelium user, logged in, its upload of the invoker file, and its connector {@code Condition Prod} with
	 * the URL of the external system as {@code url}, a protected value that occurs in no other place as {@code apiKey},
	 * and {@value #TEAM} as {@code team}.
	 */
	private Connector aConnectorOf(String invokerFile) {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String invokerKey = InvokerChanges.upload(mvc, owner, FILE_NAME, invokerFile);
		String apiKey = "Key-" + UUID.randomUUID();
		String key = ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Condition Prod", invokerKey, Map.of("url", externalSystem.url(), "apiKey", apiKey, "team", TEAM))
			.toString()));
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

	/**
	 * A test that gave {@code ok}.
	 *
	 * @param test    the response of the test
	 * @param request the request of the test at the external system
	 */
	private record Sent(MvcTestResult test, LoggedRequest request) {

	}

}
