package io.opencelium.core.monitoring.record;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * A read of an open run gives the state of each node, 2 seconds after its change at the latest. The external system holds
 * the answer to a request, so the run is open during the read.
 * <ul>
 * <li>A node with an open request shows {@code running} and its start. A node that ended also shows its end and its status
 * code, and a failed node does this too while the request of another branch is open. Each other node shows
 * {@code not-started}, also a node that waits because 20 nodes of the run are open.</li>
 * <li>An IF shows {@code done} with its branch after its condition, and a Parallel shows {@code done} while its branches
 * are open.</li>
 * <li>When the database refuses the writes, the run continues. The run record gets the start, the states and the end of the
 * run later, when the database accepts the writes again.</li>
 * <li>Neither the run record of an open run nor the application log holds a value of the run.</li>
 * </ul>
 * The run starts at 02:00:00. The clock of the application moves only when a test moves it, but the 2 seconds are real
 * time. The default admin of the setup starts and reads each run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunStateIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final String LATER = "2030-01-02T02:00:02Z";

	private static final String END = "2030-01-02T02:00:04Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	private static final Duration LONGEST_DELAY_OF_A_CHANGE = Duration.ofSeconds(2);

	/** The external system is in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private static final int MOST_OPEN_NODES = 20;

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	private static final String CLOSED = "/closed";

	/** The parents of the loggers of the application, of Spring, of Apache HttpClient and of Jayway JsonPath. */
	private static final List<String> PARENT_LOGGERS = List.of("io.opencelium", "org.springframework", "org.apache",
			"com.jayway");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunStateIntegrationTest.class, () -> dataDir);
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

	@Autowired
	RecordedJobMessages jobMessages;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private String admin;

	/** The run that the test started. */
	private String started;

	/** Each held answer needs a thread of the server, and the server needs some for itself. */
	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem(2 * MOST_OPEN_NODES);
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheExternalSystem() {
		CLOCK.set(Instant.parse(START));
		jobMessages.reset();
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711, "title": "Printer", "state": "open" }""")));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "id": 9001 }""").withStatus(201)));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
	}

	/**
	 * The log level belongs to the JVM, so it must not stay for the next test class. The run ends here, so that it sends no
	 * request during the next test.
	 */
	@AfterEach
	void logAsBeforeAndEndTheRun() {
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, null));
		external.release();
		if (started != null) {
			RunRequests.awaitTheEnd(mvc, started);
		}
	}

	/** The answer to the first request comes at 02:00:02, and the answer to the second one at 02:00:04. */
	@Test
	void readGivesTheStateTheTimesAndTheStatusCodeOfEachNodeWhileTheRequestsAreOpenOneAfterTheOther() {
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(OBJECTS);
		String run = start(WorkflowFixture.withASequence());

		awaitTheRequestTo(TICKETS);
		awaitAnOpenRunWith(run, Map.of("getTickets_1", anOpenNode(START), "createCI_1", NOT_STARTED, "notify_1",
				NOT_STARTED));

		CLOCK.set(Instant.parse(LATER));
		external.releaseAnswersTo(TICKETS);
		awaitTheRequestTo(OBJECTS);
		awaitAnOpenRunWith(run, Map.of("getTickets_1", node("done", START, LATER, 200), "createCI_1", anOpenNode(LATER),
				"notify_1", NOT_STARTED));

		CLOCK.set(Instant.parse(END));
		external.releaseAnswersTo(OBJECTS);
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record after the end")
			.containsEntry("state", "completed")
			.containsEntry("startedAt", START)
			.containsEntry("endedAt", END)
			.containsEntry("nodes", Map.of("getTickets_1", node("done", START, LATER, 200), "createCI_1",
					node("done", LATER, END, 201), "notify_1", node("done", END, END, 204)));
	}

	@Test
	void readGivesTheDoneIfAndTheDoneParallelWhenTheRequestsOfBothBranchesAreOpen() {
		external.holdAnswersTo(MESSAGES);
		external.holdAnswersTo(CLOSED);
		String run = start(WorkflowFixture.withAnIfAndAParallel());

		awaitTheRequestTo(MESSAGES);
		awaitTheRequestTo(CLOSED);

		awaitAnOpenRunWith(run, nodesOfTheOpenParallel(anOpenNode(START)));
	}

	/**
	 * The request of {@code closeTicket_1} gets 404 while the request of {@code notify_1} is open. The 404 comes only after both
	 * requests, because a failed node prevents each later request of the run.
	 */
	@Test
	void readGivesTheFailedNodeOfTheRunningRunWhenTheRequestOfAnotherBranchIsOpen() {
		external.server().stubFor(post(urlPathEqualTo(CLOSED)).willReturn(aResponse().withStatus(404)));
		external.holdAnswersTo(MESSAGES);
		external.holdAnswersTo(CLOSED);
		String run = start(WorkflowFixture.withAnIfAndAParallel());
		awaitTheRequestTo(MESSAGES);
		awaitTheRequestTo(CLOSED);

		external.releaseAnswersTo(CLOSED);

		awaitAnOpenRunWith(run, nodesOfTheOpenParallel(node("failed", START, START, 404)));
	}

	/** The Parallel has 25 branches with 1 request each. */
	@Test
	void readGivesNotStartedForTheNodesThatWaitWhen20NodesOfTheRunAreOpen() {
		external.holdAnswersTo(MESSAGES);
		String run = start(aParallelWith(25));

		awaitTheRequests(MOST_OPEN_NODES, MESSAGES);

		await().atMost(LONGEST_DELAY_OF_A_CHANGE)
			.untilAsserted(() -> assertThat(numberOfTheNodesByState(read(run))).as("the number of nodes in each state")
				.isEqualTo(Map.of("done", 1L, "running", 20L, "not-started", 5L)));
	}

	/**
	 * The database refuses each write of a run record from the moment at which the engine gets the job message. The first
	 * request shows that the run does not wait for the database. The run started at 02:00:00, and the database accepts the
	 * writes again at 02:00:02.
	 */
	@Test
	void readGivesTheStartOfTheRunLaterWhenTheDatabaseRefusesTheWritesAtTheStart() {
		external.holdAnswersTo(TICKETS);
		String key = make(WorkflowFixture.withASequence());
		jobMessages.changeEach(jobMessage -> {
			StoredRuns.refuseEachWrite(mongo, true);
			return jobMessage;
		});
		String run;
		try {
			run = startByKey(key);
			awaitTheRequestTo(TICKETS);
			CLOCK.set(Instant.parse(LATER));
			await().during(LONGEST_DELAY_OF_A_CHANGE)
				.atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(read(run)).as("the run record during the refusals")
					.containsEntry("state", "waiting"));
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertAnOpenRunWith(run, Map.of("getTickets_1", anOpenNode(START), "createCI_1",
					NOT_STARTED, "notify_1", NOT_STARTED)));
	}

	/**
	 * The database refuses each write of a run record from the first request to the second one. The second request shows that
	 * the run does not wait for the database.
	 */
	@Test
	void readGivesTheStatesLaterAndTheRunContinuesWhenTheDatabaseRefusesTheWritesForSomeTime() {
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(OBJECTS);
		String run = start(WorkflowFixture.withASequence());
		awaitTheRequestTo(TICKETS);
		Map<String, Object> before = Map.of("getTickets_1", anOpenNode(START), "createCI_1", NOT_STARTED, "notify_1",
				NOT_STARTED);
		awaitAnOpenRunWith(run, before);

		StoredRuns.refuseEachWrite(mongo, true);
		try {
			CLOCK.set(Instant.parse(LATER));
			external.releaseAnswersTo(TICKETS);
			awaitTheRequestTo(OBJECTS);
			assertStaysAnOpenRunWith(run, before);
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(read(run)).as("the run record after the refusals")
				.containsEntry("state", "running")
				.containsEntry("nodes", Map.of("getTickets_1", node("done", START, LATER, 200), "createCI_1",
						anOpenNode(LATER), "notify_1", NOT_STARTED)));
	}

	/** The last request ends, and the run with it, while the database refuses each write of a run record. */
	@Test
	void readGivesTheEndOfTheRunLaterWhenTheDatabaseRefusesTheWritesAtTheEnd() {
		external.holdAnswersTo(MESSAGES);
		String run = start(WorkflowFixture.withASequence());
		awaitTheRequestTo(MESSAGES);
		Map<String, Object> before = Map.of("getTickets_1", node("done", START, START, 200), "createCI_1",
				node("done", START, START, 201), "notify_1", anOpenNode(START));
		awaitAnOpenRunWith(run, before);

		StoredRuns.refuseEachWrite(mongo, true);
		try {
			CLOCK.set(Instant.parse(LATER));
			external.releaseAnswersTo(MESSAGES);
			assertStaysAnOpenRunWith(run, before);
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record after the refusals")
			.containsEntry("state", "completed")
			.containsEntry("endedAt", LATER)
			.containsEntry("nodes", Map.of("getTickets_1", node("done", START, START, 200), "createCI_1",
					node("done", START, START, 201), "notify_1", node("done", START, LATER, 204)));
	}

	/**
	 * The first request has an API key, and its answer has a title and a trace ID. The second request is open and holds the
	 * title and the trace ID. The loggers write at TRACE, as when an operator searches for a fault.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void theReadAndTheLogHoldNoValueOfTheRunWhenARequestWithTheValuesIsOpen(CapturedOutput output) {
		String apiKey = "Key-" + UUID.randomUUID();
		String title = "Title-" + UUID.randomUUID();
		String traceId = "Trace-" + UUID.randomUUID();
		external.server().stubFor(get(urlPathEqualTo(TICKETS))
			.willReturn(okJson("{ \"title\": \"%s\" }".formatted(title)).withHeader("X-Trace", traceId)));
		external.holdAnswersTo(OBJECTS);
		String key = make(WorkflowFixture.withNodes(nodesWithTheValues(apiKey)));
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, LogLevel.TRACE));

		String run = startByKey(key);
		awaitTheRequestTo(OBJECTS);
		awaitAnOpenRunWith(run,
				Map.of("getTickets_1", node("done", START, START, 200), "createCI_1", anOpenNode(START)));

		external.server().verify(1, postRequestedFor(urlPathEqualTo(OBJECTS)).withHeader("X-Title", equalTo(title))
			.withRequestBody(containing(traceId)));
		assertThat(LoginRequests.bodyOf(RunRequests.read(mvc, admin, run))).as("the response of the read")
			.doesNotContain(apiKey, title, traceId);
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE "));
		assertThat(output.getAll()).as("the application log").doesNotContain(apiKey, title, traceId);
	}

	/** The fields of a node with an open request in the run record: these 2 fields and no other one. */
	private static Map<String, Object> anOpenNode(String startedAt) {
		return Map.of("state", "running", "startedAt", startedAt);
	}

	/** The fields of a node with a response in the run record: these 4 fields and no other one. */
	private static Map<String, Object> node(String state, String startedAt, String endedAt, int statusCode) {
		return Map.of("state", state, "startedAt", startedAt, "endedAt", endedAt, "statusCode", statusCode);
	}

	/**
	 * The nodes of {@link WorkflowFixture#withAnIfAndAParallel()} while the request of {@code notify_1} is open. The ticket
	 * has the state open, so the IF selected {@code then}.
	 */
	private static Map<String, Object> nodesOfTheOpenParallel(Map<String, Object> closeTicket) {
		return Map.of("getTickets_1", node("done", START, START, 200), "if_1",
				Map.of("state", "done", "startedAt", START, "endedAt", START, "branch", "then"), "createCI_1",
				node("done", START, START, 201), "skipTicket_1", NOT_STARTED, "parallel_1",
				Map.of("state", "done", "startedAt", START, "endedAt", START), "notify_1", anOpenNode(START),
				"archive_1", NOT_STARTED, "closeTicket_1", closeTicket, "sendReport_1", NOT_STARTED);
	}

	private static Map<String, String> nodesWithTheValues(String apiKey) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
				  "request": { "header": { "X-Api-Key": "%s" } } }
				""".formatted(apiKey));
		nodes.put("createCI_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/objects",
				  "request": { "header": { "X-Title": "{#getTickets_1.rs.body.$.title}" },
				               "body": { "trace": "{#getTickets_1.rs.header.$.X-Trace}" } } }
				""");
		return nodes;
	}

	/** A workflow with 1 Parallel, whose branches each have 1 node that posts to {@code /messages}. */
	private static ObjectNode aParallelWith(int branches) {
		ObjectNode workflow = WorkflowFixture.withNode("parallel_1", """
				{ "type": "parallel" }
				""");
		ObjectNode nodes = (ObjectNode) workflow.at("/draft/nodes");
		ArrayNode entries = ((ObjectNode) workflow.at("/draft/order/0")).putArray("branches");
		for (int i = 1; i <= branches; i++) {
			nodes.putObject("notify_" + i)
				.put("type", "request")
				.put("method", "POST")
				.put("url", "https://api.example.com/messages");
			entries.addArray().addObject().put("alias", "notify_" + i);
		}
		return workflow;
	}

	private static Map<Object, Long> numberOfTheNodesByState(Map<String, Object> run) {
		return RunAssertions.nodesOf(run)
			.values()
			.stream()
			.map(node -> node.get("state"))
			.collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
	}

	/** The change of the last node was directly before this call, so the run record must show it in the longest delay. */
	private void awaitAnOpenRunWith(String run, Map<String, Object> nodes) {
		await().atMost(LONGEST_DELAY_OF_A_CHANGE).untilAsserted(() -> assertAnOpenRunWith(run, nodes));
	}

	/** Without the refusals, the run record would show each change in this time. */
	private void assertStaysAnOpenRunWith(String run, Map<String, Object> nodes) {
		await().during(LONGEST_DELAY_OF_A_CHANGE)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertAnOpenRunWith(run, nodes));
	}

	private void assertAnOpenRunWith(String run, Map<String, Object> nodes) {
		assertThat(read(run)).as("the run record of the open run")
			.containsEntry("state", "running")
			.containsEntry("startedAt", START)
			.containsEntry("endedAt", null)
			.containsEntry("nodes", nodes);
	}

	private static void awaitTheRequestTo(String path) {
		awaitTheRequests(1, path);
	}

	private static void awaitTheRequests(int number, String path) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(number, anyRequestedFor(urlPathEqualTo(path))));
	}

	/** The fields of the run record, which core must find. */
	private Map<String, Object> read(String run) {
		MvcTestResult read = RunRequests.read(mvc, admin, run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	private String start(ObjectNode workflow) {
		return startByKey(make(workflow));
	}

	private String startByKey(String key) {
		started = RunRequests.runOf(RunRequests.start(mvc, admin, key));
		return started;
	}

	/**
	 * Makes the workflow with a workflow name of its own, and gives its key. Each URL with the host {@code api.example.com}
	 * gets the address of the external system.
	 */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, admin,
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	/** Shows a test the moment at which the engine gets a job message. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
