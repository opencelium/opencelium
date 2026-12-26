package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.http.Fault;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fake.TestProxy;
import io.opencelium.execution.testsupport.fake.TestProxy.ProxyRequest;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * A run executes the 3 {@code request} nodes of a workflow in sequence: {@code getTickets_1}, {@code createCI_1} and
 * {@code notify_1}. Each later node reads the response of the node before it.
 * <ul>
 * <li>When each node is done, the run record shows {@code completed}. It has the start, the end and the status code of
 * each node.</li>
 * <li>After a node with an error, no later node starts. The run record shows {@code failed}, the errors of this node, and
 * {@code not-started} for each later node.</li>
 * <li>A defect of the engine gives {@code internal-error} with an error ID. The application log has the class and the lines
 * of the exception with this ID, but not its text, which can hold a value.</li>
 * <li>The latest start time is a limit only for a run that did not start. After this time, the run record still shows
 * {@code running} for an open run, and then the end of the run with its own errors.</li>
 * <li>In a tenant with a global proxy, each request goes through this proxy with its password, but not for a no-proxy
 * host. An {@code https} request goes through a tunnel, and a TLS certificate that the trust store refuses gives
 * {@code tls}.</li>
 * </ul>
 * The response to the start shows the run record from before the engine got the run, so each test reads the run record after
 * the end of the run. The external system gives the ticket 4711 and the object 9001. The clock of the application moves
 * only when a test moves it. The default admin of the setup starts and reads each run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunSequenceIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/** The external system is in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static final String PROXY_USERNAME = "oc-proxy";

	private static FakeExternalSystem external;

	private static TestProxy globalProxy;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSequenceIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@BeforeAll
	static void startTheExternalSystemAndTheProxy() {
		external = new FakeExternalSystem();
		globalProxy = new TestProxy();
	}

	@AfterAll
	static void stopTheExternalSystemAndTheProxy() {
		globalProxy.close();
		external.close();
	}

	@BeforeEach
	void resetTheClockTheSettingsAndTheExternalSystem() {
		CLOCK.set(START);
		SettingsRequests.set(mvc, "proxy.servers", "[]");
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "null");
		globalProxy.reset();
		external.release();
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711, "title": "Printer" }""")));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "id": 9001 }""").withStatus(201)));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
	}

	/** The first answer comes 2 seconds after the start of the run, and each other answer comes at once. */
	@Test
	void readGivesTheCompletedRunWithTheTimesAndTheStatusCodeOfEachNodeWhenEachNodeReadsTheOneBeforeIt() {
		external.holdAnswers();
		String run = start(aWorkflow());
		awaitTheRequests(1, TICKETS);
		CLOCK.set(Instant.parse("2030-01-02T02:00:02Z"));
		external.release();

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, run);

		assertThat(completed).as("the run record").containsEntry("state", "completed")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:00:02Z")
			.containsEntry("errors", List.of())
			.containsEntry("nodes", Map.of(
					"getTickets_1", node("done", "2030-01-02T02:00:00Z", "2030-01-02T02:00:02Z", 200),
					"createCI_1", node("done", "2030-01-02T02:00:02Z", "2030-01-02T02:00:02Z", 201),
					"notify_1", node("done", "2030-01-02T02:00:02Z", "2030-01-02T02:00:02Z", 204)));
		external.server().verify(1, postRequestedFor(urlPathEqualTo(OBJECTS)).withRequestBody(equalToJson("""
				{ "ticket": 4711, "title": "Ticket Printer" }""")));
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)).withRequestBody(equalToJson("""
				{ "text": "CI 9001" }""")));
	}

	@Test
	void readGivesTheFailedRunWithTheErrorOfTheNodeAndNoLaterNodeWhenTheSecondNodeGets404() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(aResponse().withStatus(404)));

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(aWorkflow()));

		assertThat(failed).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("nodes", Map.of(
					"getTickets_1", node("done", "2030-01-02T02:00:00Z", "2030-01-02T02:00:00Z", 200),
					"createCI_1", node("failed", "2030-01-02T02:00:00Z", "2030-01-02T02:00:00Z", 404),
					"notify_1", NOT_STARTED));
		assertThat(singleErrorOf(failed)).containsOnlyKeys("alias", "path", "code", "statusCode", "message")
			.containsEntry("alias", "createCI_1")
			.containsEntry("path", "/draft/nodes/createCI_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 404);
		assertNoRequestTo(MESSAGES);
	}

	/** The external system closes the connection without an answer, so the node has no status code. */
	@Test
	void readGivesTheFailedNodeWithoutAStatusCodeWhenTheSecondNodeGetsNoResponse() {
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(aWorkflow()));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(nodesOf(failed).get("createCI_1")).as("the node without a response")
			.containsEntry("state", "failed")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z");
		assertThat(nodesOf(failed).get("createCI_1").get("statusCode")).as("the status code of the node").isNull();
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertThat(singleErrorOf(failed)).containsEntry("alias", "createCI_1").containsEntry("code", "no-connection");
		assertThat(singleErrorOf(failed).get("statusCode")).as("the status code of the error").isNull();
		assertNoRequestTo(MESSAGES);
	}

	/** The ticket has no title, and the title of the object reads it. */
	@Test
	void readGivesTheFieldAndTheReasonAndTheExternalSystemGetsNoRequestWhenAnEarlierResponseHasNoSuchValue() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711 }""")));

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(aWorkflow()));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(failed)).containsOnlyKeys("alias", "path", "code", "reason", "message")
			.containsEntry("alias", "createCI_1")
			.containsEntry("path", "/draft/nodes/createCI_1/request/body/title")
			.containsEntry("code", "missing-value")
			.containsEntry("reason", "no-place");
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertThat(nodesOf(failed).get("createCI_1")).as("the incorrect node").containsEntry("state", "failed");
		assertNoRequestTo(OBJECTS);
		assertNoRequestTo(MESSAGES);
	}

	/** A save refuses a text as the field {@code request}, so the test changes the stored workflow. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void readGivesAnErrorIdThatIsInTheApplicationLogWhenTheEngineCannotExamineTheWorkflow(CapturedOutput output) {
		String key = aWorkflow();
		StoredWorkflows.setField(mongo, key, "nodes.notify_1.request", "a text");

		String run = start(key);
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);

		assertThat(failed).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("nodes",
					Map.of("getTickets_1", NOT_STARTED, "createCI_1", NOT_STARTED, "notify_1", NOT_STARTED));
		Map<String, Object> error = singleErrorOf(failed);
		assertThat(error).containsEntry("code", "internal-error");
		assertThat(error.get("errorId")).as("the error ID")
			.isInstanceOfSatisfying(String.class, errorId -> assertThat(errorId).isNotBlank());
		assertThat(output.getAll()).as("the application log")
			.contains((String) error.get("errorId"), run, "java.lang.IllegalArgumentException", "at io.opencelium.execution.")
			.doesNotContain("The engine cannot send the field");
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	@Test
	void readKeepsTheCompletedRunWhenItsLatestStartTimeIsOver() {
		String run = start(aWorkflow());
		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, run);
		assertThat(completed).as("the run record after its end").containsEntry("state", "completed");

		CLOCK.set(Instant.parse("2030-01-02T03:00:00Z"));

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record after its latest start time").isEqualTo(completed);
	}

	/**
	 * The latest start time is 02:01. The first request is open until 1 second after it, and the second one then gets 404.
	 */
	@Test
	void readGivesOnlyTheErrorOfTheNodeWhenTheRunFailsAfterItsLatestStartTime() {
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "1");
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(aResponse().withStatus(404)));
		external.holdAnswers();
		String run = start(aWorkflow());
		awaitTheRequests(1, TICKETS);
		awaitTheRunning(run);
		CLOCK.set(Instant.parse("2030-01-02T02:01:01Z"));
		external.release();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);

		assertThat(failed).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:01:01Z");
		assertThat(singleErrorOf(failed)).containsEntry("alias", "createCI_1").containsEntry("code", "status-code");
		assertThat(nodesOf(failed).get("createCI_1")).as("the node with the error").containsEntry("state", "failed");
		assertNoRequestTo(MESSAGES);
	}

	/**
	 * The latest start time of the first run is 02:01. Its first request is open until after this time, and a second run of
	 * the same workflow starts before the answer. The first run is open then, so its run record must not show an end.
	 */
	@Test
	void readGives2CompletedRunsWhenTheSecondStartComesAfterTheLatestStartTimeOfTheOpenFirstRun() {
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "1");
		String key = aWorkflow();
		external.holdAnswers();
		String first = start(key);
		awaitTheRequests(1, TICKETS);
		awaitTheRunning(first);
		CLOCK.set(Instant.parse("2030-01-02T02:01:01Z"));
		String second = start(key);
		awaitTheRequests(2, TICKETS);
		assertRunning(first);
		external.release();

		for (String run : List.of(first, second)) {
			await().atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record")
					.containsEntry("state", "completed")
					.containsEntry("endedAt", "2030-01-02T02:01:01Z")
					.containsEntry("errors", List.of()));
		}
		external.server().verify(2, postRequestedFor(urlPathEqualTo(MESSAGES)));
	}

	/** The proxy refuses a request without the password, so each of the 3 requests has it. */
	@Test
	void theGlobalProxyGetsEachRequestWithItsPasswordWhenTheTenantHasAGlobalProxy() {
		String password = "Pw-" + UUID.randomUUID();
		globalProxy.requireCredentials(PROXY_USERNAME, password);
		setTheGlobalProxy(password, "localhost");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(aWorkflow()));

		assertThat(completed).as("the run record").containsEntry("state", "completed");
		String login = TestProxy.basicAuthorization(PROXY_USERNAME, password);
		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.contains(new ProxyRequest("GET", external.url() + TICKETS, login),
					new ProxyRequest("POST", external.url() + OBJECTS, login),
					new ProxyRequest("POST", external.url() + MESSAGES, login));
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").hasSize(3)
			.allSatisfy(event -> assertThat(event.getRequest().containsHeader("Proxy-Authorization"))
				.as("the password of the proxy in a request to the external system")
				.isFalse());
	}

	@Test
	void theExternalSystemGetsEachRequestDirectlyWhenItsHostIsANoProxyHost() {
		setTheGlobalProxy("Pw-" + UUID.randomUUID(), "127.0.0.1");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(aWorkflow()));

		assertThat(completed).as("the run record").containsEntry("state", "completed");
		assertThat(globalProxy.requests()).as("the requests to the global proxy").isEmpty();
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").hasSize(3);
	}

	/** The TLS certificate of the external system is self-signed. */
	@Test
	void readGivesTlsWhenTheTrustStoreRefusesTheCertificateBehindTheTunnelOfTheGlobalProxy() {
		setTheGlobalProxy("Pw-" + UUID.randomUUID(), "localhost");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(aWorkflow(external.httpsUrl())));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(singleErrorOf(failed)).containsEntry("alias", "getTickets_1").containsEntry("code", "tls");
		assertThat(nodesOf(failed)).as("the nodes").containsEntry("createCI_1", NOT_STARTED)
			.containsEntry("notify_1", NOT_STARTED);
		assertThat(globalProxy.requests()).as("the requests to the global proxy")
			.isNotEmpty()
			.allMatch(request -> request.method().equals("CONNECT")
					&& request.target().equals("127.0.0.1:" + external.server().httpsPort()));
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	/** The fields of a node with a response in the run record: these 4 fields and no other one. */
	private static Map<String, Object> node(String state, String startedAt, String endedAt, int statusCode) {
		return Map.of("state", state, "startedAt", startedAt, "endedAt", endedAt, "statusCode", statusCode);
	}

	private static void awaitTheRequests(int number, String path) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(number, anyRequestedFor(urlPathEqualTo(path))));
	}

	/** No report of the engine waits for the write of the run record, so the start can be there after the first request. */
	private void awaitTheRunning(String run) {
		await().atMost(LONGEST_WAIT).untilAsserted(() -> assertRunning(run));
	}

	/** The run record shows a run that started at 02:00 and did not end. */
	private void assertRunning(String run) {
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record of the open run")
			.containsEntry("state", "running")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z");
	}

	private static void assertNoRequestTo(String path) {
		assertThat(external.server().findAll(anyRequestedFor(urlPathEqualTo(path))))
			.as("the requests to %s", path)
			.isEmpty();
	}

	private void setTheGlobalProxy(String password, String noProxyHost) {
		SettingsRequests.set(mvc, "proxy.servers", """
				[ { "id": "main", "url": "%s", "username": "%s", "password": "%s", "no-proxy-hosts": ["%s"] } ]
				""".formatted(globalProxy.url(), PROXY_USERNAME, password, noProxyHost));
	}

	/** The workflow of {@link #aWorkflow(String)} with the HTTP address of the external system. */
	private String aWorkflow() {
		return aWorkflow(external.url());
	}

	/**
	 * Makes the workflow with the sequence for the default admin, with a workflow name of its own, and gives its key.
	 *
	 * @param system the URL of the external system without a path, for each request
	 */
	private String aWorkflow(String system) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				WorkflowFixture.withASequence()
					.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", system)));
	}

	/** Starts the workflow, whose run waits at first, and gives the run ID. */
	private String start(String key) {
		MvcTestResult start = RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);
		RunAssertions.assertWaiting(start);
		return RunRequests.runOf(start);
	}

}
