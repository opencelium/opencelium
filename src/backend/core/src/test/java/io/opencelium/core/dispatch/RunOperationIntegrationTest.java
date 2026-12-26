package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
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
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * A run executes an {@code operation} node with its connector, as the connector and its invoker are at the start of the
 * run.
 * <ul>
 * <li>The authentication steps go out before the request of the node. The nodes with 1 connector share a kept value, only
 * in 1 run. A step that fails gives the error the step ID, and the node then has no status code, because the status code is
 * the one of the step.</li>
 * <li>The pagination and the error conditions of the operation apply, and so do the limit of the pages, the time limit, the
 * TLS certificate check and the proxy of the connector.</li>
 * <li>A later node reads the response of the node. It also reads the request of the node, in which a placeholder stays a
 * placeholder.</li>
 * <li>A mistake in a field of the node fails the run before its first request.</li>
 * </ul>
 * The external system answers the login of each connector with a token of its own. The proxies are test proxies on the
 * loopback address. An OpenCelium user owns the connectors and the workflow and starts it, and the default admin of the
 * setup reads the run record after the end of the run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunOperationIntegrationTest {

	private static final String LOGIN = "/oauth/token";

	private static final String STATUS = "/status";

	private static final String SEARCH = "/rest/api/3/search";

	private static final String TICKETS = "/tickets";

	private static final String MESSAGES = "/messages";

	/** The body of a raw request that reads no other node. */
	private static final String NEW_STATUS = "{ \"text\": \"New status\" }";

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	private static TestProxy globalProxy;

	private static TestProxy ownProxy;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunOperationIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	private final String clientSecret = "Secret-" + UUID.randomUUID();

	private final String token = "Token-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystemAndTheProxies() {
		external = new FakeExternalSystem();
		globalProxy = new TestProxy();
		ownProxy = new TestProxy();
	}

	@AfterAll
	static void stopTheExternalSystemAndTheProxies() {
		ownProxy.close();
		globalProxy.close();
		external.close();
	}

	@BeforeEach
	void resetTheSettingsAndTheFakes() {
		SettingsRequests.set(mvc, "proxy.servers", "[]");
		SettingsRequests.set(mvc, "runs.max-pages", "null");
		globalProxy.reset();
		ownProxy.reset();
		external.release();
		external.server().resetAll();
		answerTheLogin(clientSecret, token);
		external.server().stubFor(get(urlPathEqualTo(STATUS)).willReturn(okJson("""
				{ "version": "4.2" }""")));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@Test
	void theExternalSystemGetsTheLoginAndThenTheRequestWithTheTokenWhenTheNodeNeedsAnAuthenticationStep() {
		String connector = makeATokenDesk("Desk", clientSecret);

		Map<String, Object> run = run("getStatus_1", getStatus(connector), "notify_1", notifyWith("""
				{ "text": "Version {#getStatus_1.rs.body.$.version}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("getStatus_1")).as("the operation node").containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertThat(nodesOf(run).get("notify_1")).as("the later node").containsEntry("state", "done")
			.containsEntry("statusCode", 204);
		assertThat(requests()).containsExactly("POST " + LOGIN, "GET " + STATUS, "POST " + MESSAGES);
		external.server().verify(1, postRequestedFor(urlPathEqualTo(LOGIN))
			.withHeader("X-Client-Secret", equalTo(clientSecret)));
		external.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS))
			.withHeader("Authorization", equalTo("Bearer " + token)));
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)).withRequestBody(equalToJson("""
				{ "text": "Version 4.2" }""")));
	}

	/** In each other test, the node that reads an earlier node is a {@code request} node. */
	@Test
	void theExternalSystemGetsTheValuesWithTheirJsonTypeWhenAnOperationNodeReadsAnEarlierOperationNode() {
		external.server().stubFor(get(urlPathEqualTo(STATUS)).willReturn(okJson("""
				{ "open": 5, "teams": [ "Support", 7 ] }""")));
		external.server().stubFor(post(urlPathEqualTo(TICKETS)).willReturn(okJson("{}").withStatus(201)));
		String connector = makeAStatusDesk(external.url(), _ -> {
		});

		Map<String, Object> run = run("getStatus_1", getStatusWithoutALogin(connector), "createTicket_1", """
				{ "type": "operation", "connector": "%s", "method": "POST", "url": "{url}/tickets",
				  "request": { "header": { "X-Api-Key": "{apiKey}" },
				               "body": { "open": "{#getStatus_1.rs.body.$.open}",
				                         "teams": "{#getStatus_1.rs.body.$.teams}" } } }
				""".formatted(connector));

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("getStatus_1")).as("the earlier node").containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertThat(nodesOf(run).get("createTicket_1")).as("the later node").containsEntry("state", "done")
			.containsEntry("statusCode", 201);
		external.server().verify(1, postRequestedFor(urlPathEqualTo(TICKETS))
			.withHeader("X-Api-Key", equalTo(clientSecret))
			.withRequestBody(equalToJson("""
					{ "open": 5, "teams": [ "Support", 7 ] }""")));
	}

	/** The invoker gives the start value 0. The pages have 2, 2 and 1 of the 5 issues. */
	@Test
	void theExternalSystemGets3RequestsAndTheLaterNodeGetsAllElementsWhenTheListHas3Pages() {
		answerThePages();
		String connector = makeAnIssueTracker();

		Map<String, Object> run = run("searchIssues_1", searchIssues(connector), "notify_1", notifyWith("""
				{ "issues": "{#searchIssues_1.rs.body.$.issues[*].id}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(startValues()).containsExactly("0", "2", "4");
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)).withRequestBody(equalToJson("""
				{ "issues": [ 1, 2, 3, 4, 5 ] }""")));
	}

	@Test
	void readGivesTooManyPagesAndTheExternalSystemGetsNoThirdRequestWhenTheSettingPermits2Pages() {
		answerThePages();
		String connector = makeAnIssueTracker();
		SettingsRequests.set(mvc, "runs.max-pages", "2");

		Map<String, Object> run = run("searchIssues_1", searchIssues(connector));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "searchIssues_1").containsEntry("code", "too-many-pages");
		assertThat(nodesOf(run).get("searchIssues_1")).as("the node").containsEntry("state", "failed")
			.containsEntry("statusCode", 200);
		assertThat(startValues()).containsExactly("0", "2");
	}

	/** The connection breaks at the second page. The node shows its last response, and the error has none. */
	@Test
	void readGivesTheStatusCodeOfTheFirstPageAtTheNodeWhenTheSecondPageGetsNoResponse() {
		answerThePages();
		external.server().stubFor(get(urlPathEqualTo(SEARCH)).withQueryParam("startAt", equalTo("2"))
			.willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

		Map<String, Object> run = run("searchIssues_1", searchIssues(makeAnIssueTracker()));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "searchIssues_1")
			.containsEntry("code", "no-connection");
		assertThat(nodesOf(run).get("searchIssues_1")).as("the node").containsEntry("state", "failed")
			.containsEntry("statusCode", 200);
		assertThat(startValues()).containsExactly("0", "2");
	}

	/** The 2 connectors have the same invoker, whose token has a lifetime of 1 hour. */
	@Test
	void theExternalSystemGets1LoginForEachConnectorAndRunWhenTheTokenHasALifetime() {
		String secondSecret = "Secret-" + UUID.randomUUID();
		String secondToken = "Token-" + UUID.randomUUID();
		answerTheLogin(secondSecret, secondToken);
		String invoker = InvokerChanges.upload(mvc, owner, "token-desk.xml",
				InvokerFiles.tokenDeskWithLifetime("{url}" + LOGIN, "3600"));
		String first = makeFrom(invoker, "Desk 1", Map.of("url", external.url(), "clientSecret", clientSecret));
		String second = makeFrom(invoker, "Desk 2", Map.of("url", external.url(), "clientSecret", secondSecret));
		String workflow = makeWorkflow("getStatus_1", getStatus(first), "getStatus_2", getStatus(second), "getStatus_3",
				getStatus(first));

		assertThat(start(workflow)).as("the first run").containsEntry("state", "completed");

		assertThat(headersOf(LOGIN, "X-Client-Secret")).as("the logins of the first run")
			.containsExactly(clientSecret, secondSecret);
		assertThat(headersOf(STATUS, "Authorization")).as("the tokens of the first run")
			.containsExactly("Bearer " + token, "Bearer " + secondToken, "Bearer " + token);

		assertThat(start(workflow)).as("the second run").containsEntry("state", "completed");

		assertThat(headersOf(LOGIN, "X-Client-Secret")).as("the logins of the 2 runs")
			.containsExactly(clientSecret, secondSecret, clientSecret, secondSecret);
	}

	/** The status code 401 is the one of the authentication step, so only the error has it. */
	@Test
	void readGivesTheStepInTheErrorAndNoStatusCodeAtTheNodeWhenTheLoginGets401() {
		external.server().stubFor(post(urlPathEqualTo(LOGIN)).willReturn(aResponse().withStatus(401)));
		String connector = makeATokenDesk("Desk", clientSecret);

		Map<String, Object> run = run("getStatus_1", getStatus(connector), "notify_1", notifyWith(NEW_STATUS));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsOnlyKeys("alias", "path", "code", "step", "statusCode", "message")
			.containsEntry("alias", "getStatus_1")
			.containsEntry("path", "/draft/nodes/getStatus_1")
			.containsEntry("code", "status-code")
			.containsEntry("step", "login")
			.containsEntry("statusCode", 401);
		assertThat(nodesOf(run).get("getStatus_1")).as("the node").containsEntry("state", "failed");
		assertThat(nodesOf(run).get("getStatus_1").get("statusCode")).as("the status code of the node").isNull();
		assertThat(nodesOf(run)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertThat(requests()).containsExactly("POST " + LOGIN);
	}

	/** The operation {@code getTicket} of the invoker has an error condition for the field {@code error}. */
	@Test
	void readGivesErrorConditionWhenTheResponseWithTheStatusCode200IsAnErrorForTheInvoker() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS + "/4711")).willReturn(okJson("""
				{ "error": "The ticket is closed." }""")));
		String connector = makeFrom(InvokerChanges.uploadExample(mvc, owner), "Desk",
				Map.of("url", external.url(), "apiKey", clientSecret));

		Map<String, Object> run = run("getTicket_1", """
				{ "type": "operation", "connector": "%s", "operation": "getTicket", "method": "GET",
				  "url": "{url}/tickets/:ticketId",
				  "request": { "path": { "ticketId": 4711 }, "header": { "X-Api-Key": "{apiKey}" } } }
				""".formatted(connector));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsOnlyKeys("alias", "path", "code", "statusCode", "message")
			.containsEntry("code", "error-condition")
			.containsEntry("statusCode", 200);
		assertThat(nodesOf(run).get("getTicket_1")).as("the node").containsEntry("state", "failed")
			.containsEntry("statusCode", 200);
		external.server().verify(1, getRequestedFor(urlPathEqualTo(TICKETS + "/4711"))
			.withHeader("X-Api-Key", equalTo(clientSecret)));
	}

	/**
	 * An expression reads the public item {@code username}. The header has the computed item {@code basicAuth}, the Base64
	 * form of <code>{username}:{password}</code>, and the later node reads this header without its value.
	 */
	@Test
	void theLaterNodeGetsThePlaceholderAndNotTheCredentialWhenItReadsTheHeaderOfAnOperationNode() {
		external.server().stubFor(post(urlPathEqualTo(TICKETS)).willReturn(okJson("{}")));
		String connector = makeFrom(InvokerChanges.upload(mvc, owner, "basic-desk.xml", InvokerFiles.basicDesk()), "Desk",
				Map.of("url", external.url(), "username", "support", "password", clientSecret));

		Map<String, Object> run = run("createTicket_1", """
				{ "type": "operation", "connector": "%s", "method": "POST", "url": "{url}/tickets",
				  "request": { "header": { "Authorization": "Basic {basicAuth}" },
				               "body": { "owner": { "$oc_expr": "upper({username})" } } } }
				""".formatted(connector), "notify_1", notifyWith("""
				{ "header": "{#createTicket_1.rq.header.$.Authorization}" }"""));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		external.server().verify(1, postRequestedFor(urlPathEqualTo(TICKETS))
			.withHeader("Authorization", equalTo(TestProxy.basicAuthorization("support", clientSecret)))
			.withRequestBody(equalToJson("{ \"owner\": \"SUPPORT\" }")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)).withRequestBody(equalToJson("""
				{ "header": "Basic {basicAuth}" }""")));
	}

	@Test
	void readGivesTimeoutWhenTheAnswerComesAfterTheTimeLimitOfTheConnector() {
		String connector = makeAStatusDesk(external.url(), body -> body.put("timeoutSeconds", 1));
		external.holdAnswers();

		Map<String, Object> run = run("getStatus_1", getStatusWithoutALogin(connector));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("code", "timeout");
	}

	/** The TLS certificate of the external system is self-signed, so the trust store refuses it. */
	@Test
	void readGivesTheCompletedRunWhenTheConnectorDoesNotCheckTheTlsCertificateOfTheExternalSystem() {
		String connector = makeAStatusDesk(external.httpsUrl(), body -> body.put("tlsCertificateCheck", false));

		Map<String, Object> run = run("getStatus_1", getStatusWithoutALogin(connector));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		external.server().verify(1, getRequestedFor(urlPathEqualTo(STATUS))
			.withHeader("X-Api-Key", equalTo(clientSecret)));
	}

	@Test
	void readGivesTlsWhenTheConnectorChecksTheTlsCertificateOfTheExternalSystem() {
		String connector = makeAStatusDesk(external.httpsUrl(), _ -> {
		});

		Map<String, Object> run = run("getStatus_1", getStatusWithoutALogin(connector));

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(run)).containsEntry("alias", "getStatus_1").containsEntry("code", "tls");
		assertThat(requests()).isEmpty();
	}

	/** Each of the 2 proxies has a password of its own. */
	@Test
	void theOwnProxyGetsTheRequestsOfTheConnectorAndTheGlobalProxyOnlyTheRawRequestWhenTheConnectorHasAnOwnProxy() {
		String ownPassword = "Pw-" + UUID.randomUUID();
		String globalPassword = "Pw-" + UUID.randomUUID();
		ownProxy.requireCredentials("own-proxy", ownPassword);
		globalProxy.requireCredentials("oc-proxy", globalPassword);
		setTheGlobalProxy(globalPassword);
		ObjectNode body = ConnectorRequests.body("Desk",
				InvokerChanges.upload(mvc, owner, "token-desk.xml", InvokerFiles.tokenDesk("{url}" + LOGIN)),
				Map.of("url", external.url(), "clientSecret", clientSecret));
		body.set("proxy", ConnectorRequests.proxy("own", ownProxy.url(), "own-proxy", ownPassword));

		Map<String, Object> run = run("getStatus_1", getStatus(makeConnector(body)), "notify_1", notifyWith(NEW_STATUS));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		String own = TestProxy.basicAuthorization("own-proxy", ownPassword);
		assertThat(ownProxy.requests()).as("the requests to the own proxy")
			.contains(new ProxyRequest("POST", external.url() + LOGIN, own),
					new ProxyRequest("GET", external.url() + STATUS, own))
			.noneMatch(request -> request.target().endsWith(MESSAGES));
		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.contains(new ProxyRequest("POST", external.url() + MESSAGES,
					TestProxy.basicAuthorization("oc-proxy", globalPassword)))
			.allMatch(request -> request.target().endsWith(MESSAGES));
	}

	/** The credentials of a connector with the proxy mode {@code none} must never reach the global proxy. */
	@Test
	void theGlobalProxyGetsOnlyTheRawRequestWhenTheConnectorHasTheProxyModeNone() {
		setTheGlobalProxy("Pw-" + UUID.randomUUID());
		String connector = makeAStatusDesk(external.url(),
				body -> body.set("proxy", ConnectorRequests.proxy("none", null, null, null)));

		Map<String, Object> run = run("getStatus_1", getStatusWithoutALogin(connector), "notify_1",
				notifyWith(NEW_STATUS));

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(requests()).containsExactly("GET " + STATUS, "POST " + MESSAGES);
		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.isNotEmpty()
			.allMatch(request -> request.target().endsWith(MESSAGES));
	}

	/** The connector accepts only the address with the host {@code 127.0.0.1}. The first node of the workflow is correct. */
	@Test
	void readGivesBothMistakesAndNoRequestGoesOutWhenAFieldOf2OperationNodesIsIncorrect() {
		String connector = makeATokenDesk("Desk", clientSecret);

		Map<String, Object> run = run("notify_1", notifyWith(NEW_STATUS), "getStatus_1",
				getStatus(connector).replace("{url}", external.localhostUrl()), "getStatus_2",
				getStatus(connector).replace("GET", "TRACE"));

		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes",
					Map.of("notify_1", NOT_STARTED, "getStatus_1", NOT_STARTED, "getStatus_2", NOT_STARTED));
		assertThat(errorsOf(run)).as("the errors")
			.extracting(error -> error.get("alias"), error -> error.get("path"), error -> error.get("code"))
			.containsExactlyInAnyOrder(tuple("getStatus_1", "/draft/nodes/getStatus_1/url", "new-address"),
					tuple("getStatus_2", "/draft/nodes/getStatus_2/method", "incorrect-value"));
		assertThat(requests()).isEmpty();
	}

	/** A login with the secret gives the token. */
	private static void answerTheLogin(String secret, String token) {
		external.server().stubFor(post(urlPathEqualTo(LOGIN)).withHeader("X-Client-Secret", equalTo(secret))
			.willReturn(okJson("{ \"access_token\": \"%s\" }".formatted(token))));
	}

	private static void answerThePages() {
		Map.of("0", "[ { \"id\": 1 }, { \"id\": 2 } ]", "2", "[ { \"id\": 3 }, { \"id\": 4 } ]", "4", "[ { \"id\": 5 } ]")
			.forEach((start, issues) -> external.server()
				.stubFor(get(urlPathEqualTo(SEARCH)).withQueryParam("startAt", equalTo(start))
					.willReturn(okJson("{ \"total\": 5, \"issues\": " + issues + " }"))));
	}

	/** @return the method and the path of each request to the external system, in the order of arrival */
	private static List<String> requests() {
		return external.server()
			.getAllServeEvents()
			.reversed()
			.stream()
			.map(event -> event.getRequest().getMethod() + " " + event.getRequest().getUrl())
			.toList();
	}

	/** @return the header of each request to the path, in the order of arrival */
	private static List<String> headersOf(String path, String header) {
		return requestsTo(path).map(request -> request.getHeader(header)).toList();
	}

	/** @return the parameter {@code startAt} of each request for a page, in the order of arrival */
	private static List<String> startValues() {
		return requestsTo(SEARCH).map(request -> request.queryParameter("startAt").firstValue()).toList();
	}

	private static Stream<LoggedRequest> requestsTo(String path) {
		return external.server()
			.getAllServeEvents()
			.reversed()
			.stream()
			.map(ServeEvent::getRequest)
			.filter(request -> request.getUrl().split("\\?")[0].equals(path));
	}

	private void setTheGlobalProxy(String password) {
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "%s", "username": "oc-proxy", "password": "%s" } ]
				""".formatted(globalProxy.url(), password));
	}

	/** Makes a connector whose operation {@code getStatus} needs the authentication step {@code login}. */
	private String makeATokenDesk(String name, String secret) {
		return makeFrom(
				InvokerChanges.upload(mvc, owner, "token-desk.xml", InvokerFiles.tokenDesk("{url}" + LOGIN)), name,
				Map.of("url", external.url(), "clientSecret", secret));
	}

	/** Makes a connector whose operation {@code searchIssues} gives a list in pages. */
	private String makeAnIssueTracker() {
		return makeFrom(InvokerChanges.upload(mvc, owner, "issue-tracker.xml", InvokerFiles.paginationExample()), "Tracker",
				Map.of("url", external.url()));
	}

	/**
	 * Makes a connector without an authentication step. Its item {@code apiKey} has the client secret of the test.
	 *
	 * @param moreFields adds more fields to the body of the make, for example {@code proxy}
	 */
	private String makeAStatusDesk(String url, Consumer<ObjectNode> moreFields) {
		ObjectNode body = ConnectorRequests.body("Desk",
				InvokerChanges.upload(mvc, owner, "status-desk.xml", InvokerFiles.statusDesk("{url}/status", true, "")),
				Map.of("url", url, "apiKey", clientSecret));
		moreFields.accept(body);
		return makeConnector(body);
	}

	private String makeFrom(String invoker, String name, Map<String, String> values) {
		return makeConnector(ConnectorRequests.body(name, invoker, values));
	}

	/** Makes a connector of the owner, which core must keep, and gives its key. */
	private String makeConnector(ObjectNode connector) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, owner.sessionJwt(), connector.toString()));
	}

	private static String getStatus(String connector) {
		return """
				{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET", "url": "{url}/status",
				  "request": { "header": { "Authorization": "Bearer {accessToken}" } } }
				""".formatted(connector);
	}

	private static String getStatusWithoutALogin(String connector) {
		return """
				{ "type": "operation", "connector": "%s", "operation": "getStatus", "method": "GET", "url": "{url}/status",
				  "request": { "header": { "X-Api-Key": "{apiKey}" } } }
				""".formatted(connector);
	}

	private static String searchIssues(String connector) {
		return """
				{ "type": "operation", "connector": "%s", "operation": "searchIssues", "method": "GET",
				  "url": "{url}/rest/api/3/search" }
				""".formatted(connector);
	}

	/** @param body the body as JSON text */
	private static String notifyWith(String body) {
		return """
				{ "type": "request", "method": "POST", "url": "%s/messages", "request": { "body": %s } }
				""".formatted(external.url(), body);
	}

	/** Makes the workflow of {@link #makeWorkflow}, runs it, and gives the run record after the end of the run. */
	private Map<String, Object> run(String... aliasesAndNodes) {
		return start(makeWorkflow(aliasesAndNodes));
	}

	/**
	 * Makes a workflow of the owner, which core must keep, and gives its key.
	 *
	 * @param aliasesAndNodes the alias and the JSON text of each node, in the order of the workflow
	 */
	private String makeWorkflow(String... aliasesAndNodes) {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < aliasesAndNodes.length; i += 2) {
			nodes.put(aliasesAndNodes[i], aliasesAndNodes[i + 1]);
		}
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withNodes(nodes).put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	/** Starts the workflow, and gives the run record after the end of the run. */
	private Map<String, Object> start(String workflow) {
		return RunRequests.awaitTheEnd(mvc, RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow)));
	}

}
