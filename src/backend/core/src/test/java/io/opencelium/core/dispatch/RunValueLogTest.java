package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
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
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * No run record and no application log line holds a value of a run, a header or a body, also when an operator sets the
 * parent loggers to TRACE to search for a fault. The first node of the run has a header with an API key. The external
 * system answers with a title in the body and with a trace ID in a header. The second node sends the title in the query, in
 * a header and in the body, and the trace ID in the body. This is true when the run is completed, when the external system
 * refuses the second request and repeats the values in its answer, when a value is incorrect in the second node, when the
 * condition of an IF has the title as its result, when the title is in an element of the list of a LOOP or of a divided
 * list, and when it is the value of a global variable in a connector. It is also true for the lines that come from the save
 * of the values in the working file.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunValueLogTest {

	/** The parents of the loggers of the application, of Spring, of Apache HttpClient, of Jayway JsonPath and of SQLite. */
	private static final List<String> PARENT_LOGGERS = List.of("io.opencelium", "org.springframework", "org.apache",
			"com.jayway", "org.sqlite");

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(15);

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	/** The first node of each run, with a place for the API key. */
	private static final String GET_TICKETS = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
			  "request": { "header": { "X-Api-Key": "API-KEY" } } }
			""";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunValueLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	private final LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

	private final String apiKey = "Key-" + UUID.randomUUID();

	private final String title = "Title-" + UUID.randomUUID();

	private final String traceId = "Trace-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheExternalSystem() {
		external.server().resetAll();
	}

	/** The log level belongs to the JVM, so it must not stay for the next test class. */
	@AfterEach
	void logAsBefore() {
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, null));
	}

	@Test
	void theRunRecordAndTheLogHoldNoValueOfTheRunWhenEachNodeIsDone(CapturedOutput output) {
		answerWith(title, okJson("{ \"title\": \"%s\", \"trace\": \"%s\" }".formatted(title, traceId)));

		Map<String, Object> run = runTheWorkflow();

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertTheExternalSystemGotTheValues();
		assertNoValueIn(run, output);
	}

	@Test
	void theLogHoldsNoValueOfTheRunWhenTheWorkingFileHoldsTheRun(CapturedOutput output) {
		answerWith(title, okJson("{}"));
		external.holdAnswersTo(OBJECTS);

		String run = startTheWorkflow(WorkflowFixture.withNodes(the2Requests()));

		try {
			await("the second request").atMost(LONGEST_WAIT)
				.untilAsserted(() -> external.server().verify(1, postRequestedFor(urlPathEqualTo(OBJECTS))));
			assertThat(DataDirectoryFiles.hold(dataDir, run)).as("the run ID in the working file").isTrue();
		}
		finally {
			external.release();
		}
		assertNoValueIn(RunRequests.awaitTheEnd(mvc, run), output);
	}

	@Test
	void theRunRecordAndTheLogHoldNoValueOfTheRunWhenTheExternalSystemRefusesTheValues(CapturedOutput output) {
		answerWith(title, aResponse().withStatus(404)
			.withHeader("X-Title", title)
			.withBody("No object with %s and %s".formatted(title, traceId)));

		Map<String, Object> run = runTheWorkflow();

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(codesOf(run)).containsExactly("status-code");
		assertTheExternalSystemGotTheValues();
		assertNoValueIn(run, output);
	}

	/** A header cannot have the character after the title. */
	@Test
	void theRunRecordAndTheLogHoldNoValueOfTheRunWhenAValueIsIncorrectInALaterNode(CapturedOutput output) {
		answerWith(title + " €", okJson("{}"));

		Map<String, Object> run = runTheWorkflow();

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(codesOf(run)).containsExactly("incorrect-value");
		assertThat(external.server().findAll(postRequestedFor(urlPathEqualTo(OBJECTS)))).as("the second request")
			.isEmpty();
		assertNoValueIn(run, output);
	}

	/** The title is a text, and a condition accepts only a truth value. */
	@Test
	void theRunRecordAndTheLogHoldNoValueOfTheRunWhenTheResultOfAConditionIsAText(CapturedOutput output) {
		answerWith(title, okJson("{}"));
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", GET_TICKETS.replace("API-KEY", apiKey));
		nodes.put("if_1", """
				{ "type": "if", "condition": "{#getTickets_1.rs.body.$.title}" }
				""");

		Map<String, Object> run = runTheWorkflow(nodes);

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(codesOf(run)).containsExactly("wrong-result");
		assertNoValueIn(run, output);
	}

	@Test
	void theRunRecordAndTheLogHoldNoElementOfTheListWhenEachRoundOfALoopEnds(CapturedOutput output) {
		answerWith2Tickets();
		external.server().stubFor(post(anyUrl()).willReturn(okJson("{ \"id\": \"%s\" }".formatted(title))));
		external.server().stubFor(post(urlPathEqualTo("/objects/2"))
			.willReturn(okJson("{ \"error\": \"No object with %s\" }".formatted(title)).withStatus(404)));
		ObjectNode workflow = WorkflowFixture.withALoop();
		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).put("onError", "continue");

		Map<String, Object> run = runTheWorkflow(workflow);

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(codesOf(run)).containsExactly("status-code");
		for (String object : List.of("/objects/1", "/objects/2")) {
			external.server().verify(1, postRequestedFor(urlPathEqualTo(object)).withRequestBody(containing(title)));
		}
		assertNoValueIn(run, output);
	}

	@Test
	void theRunRecordAndTheLogHoldNoValueOfAnElementWhenEachElementOfADividedListGoesOut(CapturedOutput output) {
		answerWith2Tickets();
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("{}")));

		Map<String, Object> run = runWithTheElement("{ \"title\": \"{#getTickets_1.rs.body.$.result[*].title}\" }");

		assertThat(run).as("the run record").containsEntry("state", "completed");
		external.server().verify(2, postRequestedFor(urlPathEqualTo(OBJECTS)).withRequestBody(containing(title)));
		assertNoValueIn(run, output);
	}

	@Test
	void theRunRecordAndTheLogHoldNoValueOfAnElementWhenAnElementOfADividedListIsIncorrect(CapturedOutput output) {
		answerWith2Tickets();

		Map<String, Object> run = runWithTheElement("""
				{ "title": "{#getTickets_1.rs.body.$.result[*].title}",
				  "number": { "$oc_expr": "number({#getTickets_1.rs.body.$.result[*].title})" } }""");

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(codesOf(run)).containsExactly("incorrect-value");
		assertThat(external.server().findAll(postRequestedFor(urlPathEqualTo(OBJECTS)))).as("the requests of the list")
			.isEmpty();
		assertNoValueIn(run, output);
	}

	private Map<String, Object> runWithTheElement(String entry) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", GET_TICKETS.replace("API-KEY", apiKey));
		nodes.put("createCIs_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/objects",
				  "split": { "list": "$.tickets", "maxItems": 1 }, "request": { "body": { "tickets": [ %s ] } } }"""
			.formatted(entry));
		return runTheWorkflow(nodes);
	}

	@Test
	void theRunRecordAndTheLogHoldNoValueOfTheRunWhenTheListOfALoopIsAText(CapturedOutput output) {
		answerWith2Tickets();
		ObjectNode workflow = WorkflowFixture.withALoop();
		((ObjectNode) workflow.at("/draft/nodes/loop_1")).put("items", "{#getTickets_1.rs.body.$.result[0].title}");

		Map<String, Object> run = runTheWorkflow(workflow);

		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(codesOf(run)).containsExactly("wrong-result");
		assertNoValueIn(run, output);
	}

	@Test
	void theRunRecordAndTheLogHoldNoValueOfAGlobalVariableWhenAConnectorHasAReferenceToIt(CapturedOutput output) {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(aResponse().withStatus(404)));

		Map<String, Object> run = runTheWorkflow(Map.of("getTickets_1", """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets",
				  "request": { "header": { "X-Api-Key": "{apiKey}", "X-Title": "{team}" } } }
				""".formatted(makeAConnectorWithAReferenceToTheTitle())));

		assertThat(codesOf(run)).containsExactly("status-code");
		external.server().verify(1, getRequestedFor(urlPathEqualTo(TICKETS)).withHeader("X-Title", equalTo(title))
			.withHeader("X-Api-Key", equalTo(apiKey)));
		assertNoValueIn(run, output);
	}

	@Test
	void theRunRecordAndTheLogHoldNoTimeOfRetryAfterWhenTheNodeFailsWithoutARepeat(CapturedOutput output) {
		String seconds = "735192648301";
		String hours = "204220180";
		external.server().stubFor(get(urlPathEqualTo(TICKETS))
			.willReturn(aResponse().withStatus(429).withHeader("Retry-After", seconds)));

		Map<String, Object> run = runTheWorkflow(Map.of("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
				  "retry": { "maxAttempts": 2, "delaySeconds": 1 } }
				"""));

		external.server().verify(1, getRequestedFor(urlPathEqualTo(TICKETS)));
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertThat(codesOf(run)).containsExactly("status-code");
		assertNoValueIn(run, output);
		assertThat(run.toString()).as("the run record").doesNotContain(seconds, hours);
		assertThat(output.getAll()).as("the application log").doesNotContain(seconds, hours);
	}

	private String makeAConnectorWithAReferenceToTheTitle() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String variable = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, sessionJwt,
				GlobalVariableRequests.body(variable, "\"" + title + "\"").toString()));
		String invoker = InvokerRequests.keysOf(InvokerRequests.upload(mvc, sessionJwt,
				InvokerRequests.xmlFile("status-desk.xml",
						InvokerFiles.statusDesk("{url}/status", true, "<item name=\"team\" access=\"public\"/>"))))
			.getFirst();
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, sessionJwt,
				ConnectorRequests.body("Desk", invoker,
						Map.of("url", external.url(), "apiKey", apiKey, "team", "{#global." + variable + "}"))
					.toString()));
	}

	private void answerWith2Tickets() {
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "result": [ { "id": 1, "title": "%s" }, { "id": 2, "title": "%s" } ] }""".formatted(title, title))));
	}

	/**
	 * @param titleOfTheTicket the title in the answer to the first node, which also has the trace ID in a header
	 * @param second           the answer to the second node
	 */
	private void answerWith(String titleOfTheTicket, ResponseDefinitionBuilder second) {
		external.server().stubFor(get(urlPathEqualTo(TICKETS))
			.willReturn(okJson("{ \"title\": \"%s\" }".formatted(titleOfTheTicket)).withHeader("X-Trace", traceId)));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(second));
	}

	/** Runs the 2 nodes that send a request, and gives the run record after the end. */
	private Map<String, Object> runTheWorkflow() {
		return runTheWorkflow(the2Requests());
	}

	private Map<String, String> the2Requests() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", GET_TICKETS.replace("API-KEY", apiKey));
		nodes.put("createCI_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/objects",
				  "request": { "query": { "title": "{#getTickets_1.rs.body.$.title}" },
				               "header": { "X-Title": "{#getTickets_1.rs.body.$.title}" },
				               "body": { "title": "Ticket {#getTickets_1.rs.body.$.title}",
				                         "trace": "{#getTickets_1.rs.header.$.X-Trace}" } } }
				""");
		return nodes;
	}

	private Map<String, Object> runTheWorkflow(Map<String, String> nodes) {
		return runTheWorkflow(WorkflowFixture.withNodes(nodes));
	}

	private Map<String, Object> runTheWorkflow(ObjectNode workflow) {
		return RunRequests.awaitTheEnd(mvc, startTheWorkflow(workflow));
	}

	/**
	 * The loggers go to TRACE after the make of the workflow, so the log has only the lines of the run and of its read at
	 * this level.
	 */
	private String startTheWorkflow(ObjectNode workflow) {
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
		PARENT_LOGGERS.forEach(logger -> logging.setLogLevel(logger, LogLevel.TRACE));
		return RunRequests.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key));
	}

	private void assertTheExternalSystemGotTheValues() {
		external.server().verify(1, postRequestedFor(urlPathEqualTo(OBJECTS)).withQueryParam("title", equalTo(title))
			.withHeader("X-Title", equalTo(title))
			.withRequestBody(containing(title))
			.withRequestBody(containing(traceId)));
	}

	/** The first check shows that the loggers write their lines at the level TRACE. */
	private void assertNoValueIn(Map<String, Object> run, CapturedOutput output) {
		assertThat(output.getAll().lines()).as("the log lines at the level TRACE")
			.anyMatch(line -> line.contains(" TRACE "));
		assertThat(run.toString()).as("the run record").doesNotContain(apiKey, title, traceId);
		assertThat(output.getAll()).as("the application log").doesNotContain(apiKey, title, traceId);
	}

	@SuppressWarnings("unchecked")
	private static List<Object> codesOf(Map<String, Object> run) {
		return ((List<Map<String, Object>>) run.get("errors")).stream().map(error -> error.get("code")).toList();
	}

}
