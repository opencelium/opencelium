package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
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
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fake.TestProxy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The field {@code onError} of a node says what a failed request does to the run.
 * <ul>
 * <li>With {@code continue}, the next entry starts after each reason of a failed request. The run is completed, the node is
 * failed, and the run record has its error.</li>
 * <li>With {@code stop}, without the field, and for an incorrect node, the run fails. Its reason is the first error, and the
 * errors of the nodes that continued come after it.</li>
 * <li>A later node reads with <code>{#createCI_1.failed}</code> if the request failed. It reads the error response after a
 * status code and after an error condition. It gets no part of a response after a timeout, after a failed authentication
 * step, after a list that did not come to its end, after an error response that is larger than the size limit, and after
 * an error response through a proxy with a proxy password.</li>
 * <li>Core keeps a node without the field as it is. A stored value that no save accepts stops the run before its first
 * request.</li>
 * </ul>
 * An OpenCelium user owns the connectors and the workflow and starts it, and the default admin of the setup reads the run
 * record after the end of the run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunOnErrorIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String LOGIN = "/oauth/token";

	private static final String STATUS = "/status";

	private static final String SEARCH = "/rest/api/3/search";

	private static final String TICKET = "/tickets/4711";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static final String REPORTS = "/reports";

	private static final String CONTINUE = "\"onError\": \"continue\", ";

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final int MEGABYTE = 1_048_576;

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunOnErrorIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	MongoTemplate mongo;

	private LoggedInUser owner;

	private final String credential = "Secret-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheSettingsAndTheExternalSystem() {
		SettingsRequests.set(mvc, "runs.max-pages", "null");
		SettingsRequests.set(mvc, "runs.max-response-size-mb", "null");
		SettingsRequests.set(mvc, "proxy.servers", "[]");
		external.release();
		external.server().resetAll();
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(aResponse().withStatus(201)));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		external.server().stubFor(post(urlPathEqualTo(REPORTS)).willReturn(aResponse().withStatus(204)));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("failedAnswers")
	void readGivesTheCompletedRunWithTheErrorWhenTheRequestOfANodeWithContinueFails(String failure,
			ResponseDefinitionBuilder answer, String code, Integer statusCode) {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(answer));

		Map<String, Object> run = run("createCI_1", createCI(CONTINUE), "notify_1", notifyWith("\"New object\""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "createCI_1")
			.containsEntry("path", "/draft/nodes/createCI_1")
			.containsEntry("code", code);
		assertThat(singleErrorOf(run).get("statusCode")).as("the status code of the error").isEqualTo(statusCode);
		assertThat(nodesOf(run).get("createCI_1")).as("the failed node").containsEntry("state", "failed");
		assertThat(nodesOf(run).get("createCI_1").get("statusCode")).as("the status code of the node")
			.isEqualTo(statusCode);
		assertThat(nodesOf(run).get("notify_1")).as("the next node").containsEntry("state", "done")
			.containsEntry("statusCode", 204);
		assertThat(numberOfRequestsTo(MESSAGES)).as("the requests of the next node").isEqualTo(1);
	}

	static Stream<Arguments> failedAnswers() {
		return Stream.of(arguments("the status code 404", aResponse().withStatus(404), "status-code", 404),
				arguments("the status code 500", aResponse().withStatus(500), "status-code", 500),
				arguments("a closed connection", aResponse().withFault(Fault.EMPTY_RESPONSE), "no-connection", null));
	}

	@Test
	void readGivesTheCompletedRunWithTheErrorWhenANodeWithContinueGetsNoAnswerInTheTimeLimit() {
		String connector = makeAStatusDeskWith1Second();
		external.holdAnswersTo(STATUS);

		Map<String, Object> run = run("getStatus_1", getStatusInTime(connector), "notify_1", notifyWith("""
				{ "failed": "{#getStatus_1.failed}", "status": "{#getStatus_1.rs.status?}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "getStatus_1").containsEntry("code", "timeout");
		assertThat(nodesOf(run).get("getStatus_1")).as("the failed node").containsEntry("state", "failed");
		assertTheMessage("""
				{ "failed": true, "status": null }""");
	}

	/** The node {@code notify_1} is in the branch {@code then}, and the node {@code sendReport_1} is in {@code else}. */
	@ParameterizedTest(name = "{0} {1} gives {2}")
	@CsvSource({ "continue, 404, then", "continue, 201, else", "stop, 201, else", "none, 201, else" })
	void theIfExecutesTheBranchThenOnlyWhenTheRequestOfTheEarlierNodeFailed(String onError, int statusCode,
			String branch) {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(aResponse().withStatus(statusCode)));
		Map<String, String> nodes = nodes("createCI_1",
				createCI(onError.equals("none") ? "" : "\"onError\": \"" + onError + "\", "), "if_1",
				"{ \"type\": \"if\", \"condition\": \"{#createCI_1.failed}\" }", "notify_1", notifyWith("\"Failed\""),
				"sendReport_1", sendReport(""));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		((ObjectNode) workflow.get("draft")).set("order", JSON.readTree("""
				[ { "alias": "createCI_1" },
				  { "alias": "if_1", "then": [ { "alias": "notify_1" } ], "else": [ { "alias": "sendReport_1" } ] } ]"""));

		Map<String, Object> run = start(make(workflow));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(nodesOf(run).get("if_1")).as("the IF").containsEntry("state", "done").containsEntry("branch", branch);
		assertThat(numberOfRequestsTo(MESSAGES)).as("the requests in then").isEqualTo(branch.equals("then") ? 1 : 0);
		assertThat(numberOfRequestsTo(REPORTS)).as("the requests in else").isEqualTo(branch.equals("else") ? 1 : 0);
	}

	@Test
	void theLaterNodeGetsTheValuesOfTheErrorResponseAndOfTheRequestWhenTheNodeGets404() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "reason": "No group" }""").withStatus(404).withHeader("X-Request-Id", "r-4711")));

		Map<String, Object> run = run("createCI_1", createCI(CONTINUE), "notify_1", notifyWith("""
				{ "failed": "{#createCI_1.failed}", "status": "{#createCI_1.rs.status}",
				  "header": "{#createCI_1.rs.header.$.X-Request-Id}", "reason": "{#createCI_1.rs.body.$.reason}",
				  "title": "{#createCI_1.rq.body.$.Title}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertTheMessage("""
				{ "failed": true, "status": 404, "header": "r-4711", "reason": "No group", "title": "Router 7" }""");
	}

	/** The operation {@code getTicket} of the invoker has an error condition for the field {@code error}. */
	@Test
	void theLaterNodeGetsTheValuesOfTheResponseWhenItsErrorConditionFailsTheRequest() {
		external.server().stubFor(get(urlPathEqualTo(TICKET)).willReturn(okJson("""
				{ "error": "The ticket is closed." }""")));
		String connector = makeFrom(InvokerChanges.uploadExample(mvc, owner),
				Map.of("url", external.url(), "apiKey", credential));

		Map<String, Object> run = run("getTicket_1", """
				{ "type": "operation", %s "connector": "%s", "operation": "getTicket", "method": "GET",
				  "url": "{url}/tickets/:ticketId",
				  "request": { "path": { "ticketId": 4711 }, "header": { "X-Api-Key": "{apiKey}" } } }
				""".formatted(CONTINUE, connector), "notify_1", notifyWith("""
				{ "failed": "{#getTicket_1.failed}", "status": "{#getTicket_1.rs.status}",
				  "error": "{#getTicket_1.rs.body.$.error}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "getTicket_1").containsEntry("code", "error-condition");
		assertTheMessage("""
				{ "failed": true, "status": 200, "error": "The ticket is closed." }""");
	}

	/** The status code alone tells that the request failed, so the size of the body changes only what a later node can read. */
	@Test
	void theLaterNodeGetsNoPartOfTheResponseWhenTheBodyOfThe404IsLargerThanTheSizeLimit() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS))
			.willReturn(aResponse().withStatus(404).withBody("x".repeat(MEGABYTE + 1))));
		SettingsRequests.set(mvc, "runs.max-response-size-mb", "1");

		Map<String, Object> run = run("createCI_1", createCI(CONTINUE), "notify_1", notifyWith("""
				{ "failed": "{#createCI_1.failed}", "status": "{#createCI_1.rs.status?}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "createCI_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 404);
		assertTheMessage("""
				{ "failed": true, "status": null }""");
	}

	/** The proxy can write this response itself, and such a page can repeat the proxy password. */
	@Test
	void theLaterNodeGetsNoPartOfTheResponseWhenThe404ComesThroughAProxyWithAProxyPassword() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("{}").withStatus(404)));

		try (TestProxy proxy = new TestProxy()) {
			proxy.requireCredentials("oc-proxy", credential);
			SettingsRequests.set(mvc, "proxy.servers", """
					[ { "id": "main", "url": "%s", "username": "oc-proxy", "password": "%s" } ]
					""".formatted(proxy.url(), credential));

			Map<String, Object> run = run("createCI_1", createCI(CONTINUE), "notify_1", notifyWith("""
					{ "failed": "{#createCI_1.failed}", "status": "{#createCI_1.rs.status?}",
					  "body": "{#createCI_1.rs.body?}" }"""));

			assertThat(run).as("the run record").containsEntry("state", "completed");
			assertThat(singleErrorOf(run)).containsEntry("alias", "createCI_1")
				.containsEntry("code", "status-code")
				.containsEntry("statusCode", 404);
			assertThat(proxy.requests()).as("the requests to the proxy").hasSize(2);
		}
		assertTheMessage("""
				{ "failed": true, "status": null, "body": null }""");
	}

	/**
	 * The external system gave 2 or 4 of the 5 issues. A later node must not take them for the full list, also when the only
	 * page has a full response with the status code 200.
	 */
	@ParameterizedTest(name = "{0} permitted, {1} requests")
	@CsvSource({ "1, 1", "2, 2" })
	void theLaterNodeGetsNoElementOfTheListWhenTheListHasMorePagesThanTheLimit(String maxPages, int requests) {
		answerThePages();
		SettingsRequests.set(mvc, "runs.max-pages", maxPages);

		Map<String, Object> run = run("searchIssues_1", searchIssues(makeAnIssueTracker()), "notify_1", notifyWith("""
				{ "failed": "{#searchIssues_1.failed}", "issues": "{#searchIssues_1.rs.body.$.issues[*].id?}",
				  "status": "{#searchIssues_1.rs.status?}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "searchIssues_1").containsEntry("code", "too-many-pages");
		assertThat(numberOfRequestsTo(SEARCH)).as("the requests for a page").isEqualTo(requests);
		assertTheMessage("""
				{ "failed": true, "issues": null, "status": null }""");
	}

	/** No page of the list came before the error response, so nobody can take it for a part of the list. */
	@Test
	void theLaterNodeGetsTheValuesOfTheErrorResponseWhenTheFirstPageGets404() {
		external.server().stubFor(get(urlPathEqualTo(SEARCH)).willReturn(okJson("""
				{ "reason": "No project" }""").withStatus(404)));

		Map<String, Object> run = run("searchIssues_1", searchIssues(makeAnIssueTracker()), "notify_1", notifyWith("""
				{ "failed": "{#searchIssues_1.failed}", "status": "{#searchIssues_1.rs.status}",
				  "reason": "{#searchIssues_1.rs.body.$.reason}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "searchIssues_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 404);
		assertThat(numberOfRequestsTo(SEARCH)).as("the requests for a page").isEqualTo(1);
		assertTheMessage("""
				{ "failed": true, "status": 404, "reason": "No project" }""");
	}

	/** The error response of the second page is full, but the first page is a part of a list. */
	@Test
	void theLaterNodeGetsNoPartOfTheResponseAndNoOtherPageIsReadWhenTheSecondPageGets404() {
		answerThePages();
		external.server().stubFor(get(urlPathEqualTo(SEARCH)).withQueryParam("startAt", equalTo("2"))
			.willReturn(okJson("""
					{ "total": 5, "issues": [ { "id": 99 } ] }""").withStatus(404)));

		Map<String, Object> run = run("searchIssues_1", searchIssues(makeAnIssueTracker()), "notify_1", notifyWith("""
				{ "failed": "{#searchIssues_1.failed}", "issues": "{#searchIssues_1.rs.body.$.issues[*].id?}",
				  "status": "{#searchIssues_1.rs.status?}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "searchIssues_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 404);
		assertThat(numberOfRequestsTo(SEARCH)).as("the requests for a page").isEqualTo(2);
		assertTheMessage("""
				{ "failed": true, "issues": null, "status": null }""");
	}

	/** The response to the authentication step can hold a credential, so no later node can read it. */
	@Test
	void theLaterNodeGetsNoPartOfTheResponseWhenAnAuthenticationStepFails() {
		external.server().stubFor(post(urlPathEqualTo(LOGIN)).willReturn(okJson("""
				{ "version": "the version of the step" }""").withStatus(401)));
		String connector = makeFrom(
				InvokerChanges.upload(mvc, owner, "token-desk.xml", InvokerFiles.tokenDesk("{url}" + LOGIN)),
				Map.of("url", external.url(), "clientSecret", credential));

		Map<String, Object> run = run("getStatus_1", """
				{ "type": "operation", %s "connector": "%s", "operation": "getStatus", "method": "GET",
				  "url": "{url}/status", "request": { "header": { "Authorization": "Bearer {accessToken}" } } }
				""".formatted(CONTINUE, connector), "notify_1", notifyWith("""
				{ "failed": "{#getStatus_1.failed}", "status": "{#getStatus_1.rs.status?}",
				  "body": "{#getStatus_1.rs.body?}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "getStatus_1")
			.containsEntry("code", "status-code")
			.containsEntry("step", "login")
			.containsEntry("statusCode", 401);
		assertThat(numberOfRequestsTo(STATUS)).as("the requests of the node itself").isZero();
		assertTheMessage("""
				{ "failed": true, "status": null, "body": null }""");
	}

	@Test
	void readGivesTheFailedRunWithTheMissingValueFirstWhenALaterNodeReadsTheResponseThatDidNotCome() {
		String connector = makeAStatusDeskWith1Second();
		external.holdAnswersTo(STATUS);

		Map<String, Object> run = run("getStatus_1", getStatusInTime(connector), "notify_1", notifyWith("""
				{ "version": "{#getStatus_1.rs.body.$.version}" }"""), "sendReport_1", sendReport(""));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(run)).as("the errors")
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"),
					error -> error.get("reason"))
			.containsExactly(
					tuple("notify_1", "/draft/nodes/notify_1/request/body/version", "missing-value", "not-executed"),
					tuple("getStatus_1", "/draft/nodes/getStatus_1", "timeout", null));
		assertThat(nodesOf(run)).as("the nodes").containsEntry("sendReport_1", NOT_STARTED);
		assertThat(numberOfRequestsTo(MESSAGES)).as("the requests of the incorrect node").isZero();
	}

	/** The first node continues, and the second one does not. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"onError\": \"stop\", ", "" })
	void readGivesTheFailedRunWithTheErrorOfTheStopFirstWhenALaterNodeWithoutContinueGets404(String onError) {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(aResponse().withStatus(404)));
		external.server().stubFor(post(urlPathEqualTo(REPORTS)).willReturn(aResponse().withStatus(404)));

		Map<String, Object> run = run("createCI_1", createCI(CONTINUE), "sendReport_1", sendReport(onError), "notify_1",
				notifyWith("\"New report\""));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(run)).as("the errors")
			.extracting(error -> error.get("alias"), error -> error.get("code"), error -> error.get("statusCode"))
			.containsExactly(tuple("sendReport_1", "status-code", 404), tuple("createCI_1", "status-code", 404));
		assertThat(nodesOf(run).get("createCI_1")).as("the node that continued").containsEntry("state", "failed");
		assertThat(nodesOf(run).get("sendReport_1")).as("the node of the stop").containsEntry("state", "failed");
		assertThat(nodesOf(run)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertThat(numberOfRequestsTo(MESSAGES)).as("the requests of the last node").isZero();
	}

	/** A start gives no start data, so the node has no value for its title. */
	@Test
	void readGivesTheFailedRunWhenTheNodeWithContinueIsIncorrect() {
		Map<String, Object> run = run("createCI_1", createCI(CONTINUE).replace("Router 7", "{#webhook.body.$.title}"),
				"notify_1", notifyWith("\"New object\""));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "createCI_1")
			.containsEntry("path", "/draft/nodes/createCI_1/request/body/Title")
			.containsEntry("code", "missing-value");
		assertThat(nodesOf(run)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	/** A save refuses each of these values, so the test changes the stored workflow. */
	@ParameterizedTest(name = "{1} at {0}")
	@MethodSource("valuesThatNoSaveAccepts")
	void readGivesInternalErrorAndNoRequestGoesOutWhenTheStoredOnErrorIsOneThatNoSaveAccepts(String alias, Object value) {
		String workflow = make(WorkflowFixture.withNodes(nodes("notify_1", notifyWith("\"New object\""), "createCI_1",
				createCI(""), "if_1", "{ \"type\": \"if\", \"condition\": \"1 == 1\" }")));
		StoredWorkflows.setField(mongo, workflow, "nodes." + alias + ".onError", value);

		Map<String, Object> run = start(workflow);

		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes", Map.of("notify_1", NOT_STARTED, "createCI_1", NOT_STARTED, "if_1", NOT_STARTED));
		assertThat(singleErrorOf(run)).containsEntry("code", "internal-error");
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	static Stream<Arguments> valuesThatNoSaveAccepts() {
		return Stream.of(arguments("createCI_1", "skip"), arguments("createCI_1", "Continue"),
				arguments("createCI_1", true), arguments("createCI_1", null), arguments("if_1", "continue"));
	}

	@Test
	void makeKeepsOnErrorAndAddsNoDefaultWhenANodeHasNoOnError() {
		String workflow = make(WorkflowFixture.withNodes(nodes("createCI_1", createCI(CONTINUE), "sendReport_1",
				sendReport("\"onError\": \"stop\", "), "notify_1", notifyWith("\"New object\""))));

		Document stored = StoredWorkflows.workflow(mongo, workflow).get("nodes", Document.class);
		assertThat(stored.get("createCI_1", Document.class)).as("the node with continue")
			.containsEntry("onError", "continue");
		assertThat(stored.get("sendReport_1", Document.class)).as("the node with stop").containsEntry("onError", "stop");
		assertThat(stored.get("notify_1", Document.class)).as("the node without the field").doesNotContainKey("onError");
	}

	/** The node {@code notify_1} sent 1 request with this body. */
	private static void assertTheMessage(String body) {
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)).withRequestBody(equalToJson(body)));
	}

	private static int numberOfRequestsTo(String path) {
		return external.server().findAll(anyRequestedFor(urlPathEqualTo(path))).size();
	}

	/** The pages have 2, 2 and 1 of the 5 issues. */
	private static void answerThePages() {
		Map.of("0", "[ { \"id\": 1 }, { \"id\": 2 } ]", "2", "[ { \"id\": 3 }, { \"id\": 4 } ]", "4", "[ { \"id\": 5 } ]")
			.forEach((start, issues) -> external.server()
				.stubFor(get(urlPathEqualTo(SEARCH)).withQueryParam("startAt", equalTo(start))
					.willReturn(okJson("{ \"total\": 5, \"issues\": " + issues + " }"))));
	}

	/** @param onError the field with its value and a comma, or an empty text for a node without the field */
	private static String createCI(String onError) {
		return """
				{ "type": "request", %s "method": "POST", "url": "%s/objects",
				  "request": { "body": { "Title": "Router 7" } } }
				""".formatted(onError, external.url());
	}

	/** @param onError the field as {@link #createCI} gets it */
	private static String sendReport(String onError) {
		return "{ \"type\": \"request\", %s \"method\": \"POST\", \"url\": \"%s/reports\" }".formatted(onError,
				external.url());
	}

	/** @param body the body as JSON text */
	private static String notifyWith(String body) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/messages", "request": { "body": %s } }
				""".formatted(external.url(), body);
	}

	private static String getStatusInTime(String connector) {
		return """
				{ "type": "operation", %s "connector": "%s", "operation": "getStatus", "method": "GET",
				  "url": "{url}/status", "request": { "header": { "X-Api-Key": "{apiKey}" } } }
				""".formatted(CONTINUE, connector);
	}

	private static String searchIssues(String connector) {
		return """
				{ "type": "operation", %s "connector": "%s", "operation": "searchIssues", "method": "GET",
				  "url": "{url}/rest/api/3/search" }
				""".formatted(CONTINUE, connector);
	}

	/** Makes a connector whose requests have a time limit of 1 second. */
	private String makeAStatusDeskWith1Second() {
		ObjectNode body = ConnectorRequests.body("Desk",
				InvokerChanges.upload(mvc, owner, "status-desk.xml", InvokerFiles.statusDesk("{url}/status", true, "")),
				Map.of("url", external.url(), "apiKey", credential));
		body.put("timeoutSeconds", 1);
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	/** Makes a connector whose operation {@code searchIssues} gives a list in pages. */
	private String makeAnIssueTracker() {
		return makeFrom(InvokerChanges.upload(mvc, owner, "issue-tracker.xml", InvokerFiles.paginationExample()),
				Map.of("url", external.url()));
	}

	private String makeFrom(String invoker, Map<String, String> values) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(),
				ConnectorRequests.body("Desk", invoker, values).toString()));
	}

	/** @param aliasesAndNodes the alias and the JSON text of each node, in the order of the workflow */
	private static Map<String, String> nodes(String... aliasesAndNodes) {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < aliasesAndNodes.length; i += 2) {
			nodes.put(aliasesAndNodes[i], aliasesAndNodes[i + 1]);
		}
		return nodes;
	}

	/** Makes a workflow with the nodes in sequence, runs it, and gives the run record after the end of the run. */
	private Map<String, Object> run(String... aliasesAndNodes) {
		return start(make(WorkflowFixture.withNodes(nodes(aliasesAndNodes))));
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	/** Starts the workflow, and gives the run record after the end of the run. */
	private Map<String, Object> start(String workflow) {
		return RunRequests.startAndAwaitTheEnd(mvc, owner.sessionJwt(), workflow);
	}

}
