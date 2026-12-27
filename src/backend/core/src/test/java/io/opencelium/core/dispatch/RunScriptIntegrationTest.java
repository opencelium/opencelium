package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredGlobalVariables;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run executes each script node, and a later node sends its result to the external system.
 * <ul>
 * <li>The run record shows {@code done} for the script node. A number that JavaScript cannot hold comes to the external
 * system as a text with each digit.</li>
 * <li>The script does not start when an input has no value. The run record then shows {@code missing-value} at the input.
 * With {@code ?}, the code reads {@code null}. A script that stops with an error gives {@code script-failed} at the node. No
 * later node starts after these errors.</li>
 * <li>The engine examines each script again at the start of a run, because a script can become incorrect after its save.
 * The run then fails before its first request, and the run record shows each mistake at its place: {@code secret-place} at an
 * input, {@code script-syntax} at a code, with the line, and {@code script-outside-limits} at a code that needs more memory
 * than the setting permits.</li>
 * <li>The engine cannot run a script that gives the items of a LOOP yet. Such a script without a mistake fails the run
 * before its first request too, with the code {@code script-not-supported} next to the error of the LOOP. This reason is for
 * the full run, so it has no alias and no path.</li>
 * <li>After a change that removes an incorrect script, the next run of the same workflow is completed.</li>
 * </ul>
 * The response to the start shows the run record from before the engine got the run, so each test reads the run record
 * after the end of the run. The clock of the application does not move. The default admin of the setup makes and starts
 * each workflow. {@link RunRequestScriptIntegrationTest} has the scripts that give a value of a request,
 * {@link RunConditionScriptIntegrationTest} has the ones that give a condition, and {@link RunScriptLogTest} has the
 * protection of the values.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunScriptIntegrationTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunScriptIntegrationTest.class, () -> dataDir);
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
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheSettingsAndTheExternalSystem() {
		mongo.getCollection("settings").deleteMany(new Document());
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("""
				{ "id": 9001, "title": "Printer" }""")));
	}

	/** The script node is between 2 requests, and the last request reads its result. */
	@Test
	void readGivesDoneForEachNodeAndTheExternalSystemGetsTheResultWhenAScriptNodeCountsAList() {
		answerWithTheTickets("""
				{ "result": [ { "id": 1, "state": "open" }, { "id": 2, "state": "closed" },
				              { "id": 3, "state": "open" } ] }""");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(make(aScriptBetween2Requests(
				"{ \"tickets\": \"{#getTickets_1.rs.body.$.result}\", \"state\": \"open\" }",
				"const ids = tickets.filter(ticket => ticket.state === state).map(ticket => ticket.id); "
						+ "return { open: ids.length, ids: ids };",
				"{ \"count\": \"{#script_1.result.$.open}\", \"all\": \"{#script_1.result}\" }"))));

		assertThat(completed).as("the run record").containsEntry("state", "completed")
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("errors", List.of());
		assertThat(statesOf(completed)).as("the states of the nodes")
			.isEqualTo(Map.of("getTickets_1", "done", "script_1", "done", "notify_1", "done"));
		assertTheMessage("{ \"count\": 2, \"all\": { \"open\": 2, \"ids\": [ 1, 3 ] } }");
	}

	/** The second ID is the largest whole number that JavaScript holds exactly. */
	@Test
	void readGivesTheCompletedRunAndTheExternalSystemGetsEachDigitWhenAScriptReturnsALargeId() {
		answerWithTheTickets("{ \"id\": 9007199254740993, \"parent\": 9007199254740991 }");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(make(aScriptBetween2Requests(
				"{ \"id\": \"{#getTickets_1.rs.body.$.id}\", \"parent\": \"{#getTickets_1.rs.body.$.parent}\" }",
				"return [id, parent];", "{ \"ids\": \"{#script_1.result}\" }"))));

		assertThat(completed).as("the run record").containsEntry("state", "completed");
		assertTheMessage("{ \"ids\": [ \"9007199254740993\", 9007199254740991 ] }");
	}

	/** The ticket has no team and no owner. */
	@Test
	void readGivesMissingValueAtEachInputAndNoLaterNodeWhenAnEarlierResponseHasNoSuchValue() {
		answerWithTheTickets("{ \"id\": 4711 }");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(make(aScriptBetween2Requests("""
				{ "id": "{#getTickets_1.rs.body.$.id}", "team": "{#getTickets_1.rs.body.$.team}",
				  "owner": "{#getTickets_1.rs.body.$.owner}" }""", "return 5;", "{ \"id\": \"{#script_1.result}\" }"))));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(statesOf(failed)).as("the states of the nodes")
			.isEqualTo(Map.of("getTickets_1", "done", "script_1", "failed", "notify_1", "not-started"));
		assertThat(errorsOf(failed)).as("the errors")
			.satisfiesExactlyInAnyOrder(error -> assertMissingValue("/draft/nodes/script_1/inputs/team", error),
					error -> assertMissingValue("/draft/nodes/script_1/inputs/owner", error));
		assertNoMessage();
	}

	@Test
	void readGivesTheCompletedRunAndTheCodeReadsNullWhenTheReferencePermitsAMissingValue() {
		answerWithTheTickets("{ \"id\": 4711 }");

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(make(aScriptBetween2Requests(
				"{ \"team\": \"{#getTickets_1.rs.body.$.team?}\" }", "return { isNull: team === null };",
				"{ \"result\": \"{#script_1.result}\" }"))));

		assertThat(completed).as("the run record").containsEntry("state", "completed");
		assertTheMessage("{ \"result\": { \"isNull\": true } }");
	}

	/** The title has no field, so the second access stops the code. */
	@Test
	void readGivesScriptFailedAtTheNodeAndNoLaterNodeWhenTheScriptStopsWithAnError() {
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(make(aScriptBetween2Requests(
				"{ \"title\": \"{#getTickets_1.rs.body.$.title}\" }", "return title.owner.name;",
				"{ \"owner\": \"{#script_1.result}\" }"))));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(statesOf(failed)).as("the states of the nodes")
			.isEqualTo(Map.of("getTickets_1", "done", "script_1", "failed", "notify_1", "not-started"));
		assertThat(errorsOf(failed)).as("the errors")
			.singleElement()
			.satisfies(error -> assertThat(error).containsEntry("alias", "script_1")
				.containsEntry("path", "/draft/nodes/script_1")
				.containsEntry("code", "script-failed"));
		assertNoMessage();
	}

	@Test
	void readGivesTheFailedRunWithoutAStartedNodeWhenTheItemsOfALoopAreAScript() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		((ObjectNode) workflow.at("/draft/nodes/loop_1")).putObject("items")
			.putObject("$oc_script")
			.put("code", "return all;")
			.putObject("inputs")
			.put("all", "{#getTickets_1.rs.body.$.result}");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(make(workflow)));

		assertThat(failed).as("the run record").containsEntry("state", "failed").containsEntry("startedAt", null);
		assertThat(statesOf(failed).values()).as("the states of the nodes").containsOnly("not-started");
		assertThat(errorsOf(failed)).as("the errors")
			.satisfiesExactlyInAnyOrder(RunScriptIntegrationTest::assertScriptNotSupported,
					error -> assertThat(error).containsEntry("code", "loop-not-supported").containsEntry("alias", "loop_1"));
		assertNoRequest();
	}

	/**
	 * The script gives a value in the body of {@code notify_1}, a node in a branch of a Parallel in the LOOP. The engine can
	 * run this script, but not the LOOP around it.
	 */
	@Test
	void readGivesOnlyTheErrorOfTheLoopWhenAFieldOfANodeInTheLoopIsAScript() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "notify_1", """
				{ "text": { "$oc_script": { "code": "return 'CI';" } } }
				""");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(make(workflow)));

		assertThat(failed).as("the run record").containsEntry("state", "failed").containsEntry("startedAt", null);
		assertThat(errorsOf(failed)).as("the errors")
			.singleElement()
			.satisfies(error -> assertThat(error).containsEntry("code", "loop-not-supported")
				.containsEntry("alias", "loop_1"));
		assertNoRequest();
	}

	/**
	 * The script gives a text, which is no correct condition, and an expression then takes its place. The body of
	 * {@code notify_1} has the key of a script only as a text.
	 */
	@Test
	void readGivesTheCompletedRunWhenAChangeRemovedTheScriptOfTheConditionAfterAFailedRun() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("if_1", """
				{ "type": "if", "condition": { "$oc_script": { "code": "return 'yes';" } } }
				""");
		nodes.put("notify_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/messages",
				  "request": { "body": { "text": "$oc_script {#getTickets_1.rs.body.$.id}" } } }
				""");
		String key = make(WorkflowFixture.withNodes(nodes));
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(key));
		assertThat(errorsOf(failed)).as("the errors of the run with the script")
			.singleElement()
			.satisfies(error -> assertThat(error).containsEntry("code", "wrong-result").containsEntry("alias", "if_1"));
		assertNoMessage();
		assertThat(WorkflowRequests.patch(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key, "\"1\"", """
				[ { "op": "replace", "path": "/draft/nodes/if_1/condition",
				    "value": "{#getTickets_1.rs.body.$.id} > 9000" } ]
				""")).as("the change of the workflow").hasStatusOk();

		Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, start(key));

		assertThat(completed).as("the run record without a script").containsEntry("state", "completed")
			.containsEntry("errors", List.of());
		external.server().verify(1, postRequestedFor(urlPathEqualTo("/messages")).withRequestBody(equalToJson("""
				{ "text": "$oc_script 9001" }""")));
	}

	/**
	 * Core refuses to make a global variable secret while a workflow uses it, but a save can come at the same time as this
	 * change. So the test replaces the stored global variable with a secret one that has the same name.
	 */
	@Test
	void readGivesSecretPlaceAtTheInputWhenTheGlobalVariableOfAScriptBecameSecretAfterTheSave() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String name = GlobalVariableRequests.aName();
		String token = "Token-" + UUID.randomUUID();
		String variable = GlobalVariableRequests
			.keyOf(GlobalVariableRequests.make(mvc, admin, GlobalVariableRequests.body(name, "\"Support\"").toString()));
		String key = make(aRequestAndThenAScript("{ \"team\": \"{#global." + name + "}\" }", "return team;"));
		StoredGlobalVariables.remove(mongo, variable);
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, admin,
				GlobalVariableRequests.secretBody(name, token, external.url()).toString()));

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(key));

		assertFailedBeforeTheFirstNode(failed);
		assertThat(errorsOf(failed)).as("the errors")
			.singleElement()
			.satisfies(error -> assertThat(error).containsOnlyKeys("alias", "path", "code", "message")
				.containsEntry("alias", "script_1")
				.containsEntry("path", "/draft/nodes/script_1/inputs/team")
				.containsEntry("code", "secret-place"));
		assertThat(failed.toString()).as("the run record").doesNotContain(token);
	}

	/**
	 * A save refuses this code, but a new version of the script engine can refuse a code that an earlier one accepted. So
	 * the test changes the stored code. The cause of the script engine names the word before the brace in line 3.
	 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void readGivesScriptSyntaxWithTheLineAndWithoutAWordOfTheCodeWhenAStoredCodeHasASyntaxError(CapturedOutput output) {
		String hidden = "hidden" + UUID.randomUUID().toString().replace("-", "");
		String key = make(aRequestAndThenAScript("{ \"title\": \"{#getTickets_1.rs.body.$.title}\" }", "return title;"));
		StoredWorkflows.setField(mongo, key, "nodes.script_1.code",
				"const open = 5;\n\nif " + hidden + " { }\nreturn title;");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(key));

		assertFailedBeforeTheFirstNode(failed);
		assertThat(errorsOf(failed)).as("the errors")
			.singleElement()
			.satisfies(error -> assertThat(error).containsOnlyKeys("alias", "path", "code", "line", "message")
				.containsEntry("alias", "script_1")
				.containsEntry("path", "/draft/nodes/script_1/code")
				.containsEntry("code", "script-syntax")
				.containsEntry("line", 3));
		assertThat(failed.toString()).as("the run record").doesNotContain(hidden);
		assertThat(output.getAll()).as("the application log").doesNotContain(hidden);
	}

	/**
	 * The code needs from 32 to 64 MB, because QuickJS writes out all letters of Unicode for each pattern. The check at a
	 * save has 32 MB, so the test changes the stored code. The first run has the default of the setting, 128 MB. But all
	 * scripts together have an eighth of the memory of the process, so a script of this test has 64 MB then. The first run
	 * sends its request, because its examination finds no mistake.
	 */
	@Test
	void readGivesScriptOutsideLimitsOnlyAfterTheChangeWhenAnAdminSetsLessMemoryForAScript() {
		String key = make(aRequestAndThenAScript("{}", "return 5;"));
		StoredWorkflows.setField(mongo, key, "nodes.script_1.code", "return [" + "/\\p{L}/u,".repeat(2_000) + "];");

		Map<String, Object> withTheDefault = RunRequests.awaitTheEnd(mvc, start(key));
		int requestsWithTheDefault = external.server().getAllServeEvents().size();
		external.server().resetRequests();
		SettingsRequests.set(mvc, "runs.max-script-memory-mb", "32");
		Map<String, Object> withTheNewLimit = RunRequests.awaitTheEnd(mvc, start(key));

		assertThat(statesOf(withTheDefault)).as("the states with the default of the setting")
			.isEqualTo(Map.of("getTickets_1", "done", "script_1", "done"));
		assertThat(requestsWithTheDefault).as("the requests with the default of the setting").isEqualTo(1);
		assertFailedBeforeTheFirstNode(withTheNewLimit);
		assertThat(errorsOf(withTheNewLimit)).as("the errors with the new limit")
			.singleElement()
			.satisfies(error -> assertThat(error).containsOnlyKeys("alias", "path", "code", "message")
				.containsEntry("alias", "script_1")
				.containsEntry("path", "/draft/nodes/script_1/code")
				.containsEntry("code", "script-outside-limits"));
	}

	/**
	 * @param inputs the JSON object with the inputs of the script node {@code script_1}
	 * @return a workflow with the raw request {@code getTickets_1}, and then the script node
	 */
	private static ObjectNode aRequestAndThenAScript(String inputs, String code) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("script_1", "{ \"type\": \"script\", \"inputs\": " + inputs + ", \"code\": \"" + code + "\" }");
		return WorkflowFixture.withNodes(nodes);
	}

	/**
	 * @param inputs the JSON object with the inputs of the script node {@code script_1}
	 * @param body   the JSON body of the request {@code notify_1}, which can read the result of the script
	 * @return a workflow with the raw request {@code getTickets_1}, then the script node, and then {@code notify_1}
	 */
	private static ObjectNode aScriptBetween2Requests(String inputs, String code, String body) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("script_1", "{ \"type\": \"script\", \"inputs\": " + inputs + ", \"code\": \"" + code + "\" }");
		nodes.put("notify_1", "{ \"type\": \"request\", \"method\": \"POST\", "
				+ "\"url\": \"https://api.example.com/messages\", \"request\": { \"body\": " + body + " } }");
		return WorkflowFixture.withNodes(nodes);
	}

	/** The external system answers the first request of each workflow with this JSON body. */
	private static void answerWithTheTickets(String body) {
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson(body)));
	}

	/** Asserts that the external system got the message of {@code notify_1} 1 time, with this JSON body. */
	private static void assertTheMessage(String body) {
		external.server().verify(1,
				postRequestedFor(urlPathEqualTo("/messages")).withRequestBody(equalToJson(body)));
	}

	private static void assertNoMessage() {
		external.server().verify(0, postRequestedFor(urlPathEqualTo("/messages")));
	}

	private static void assertMissingValue(String path, Map<String, Object> error) {
		assertThat(error).containsEntry("alias", "script_1")
			.containsEntry("path", path)
			.containsEntry("code", "missing-value")
			.containsEntry("reason", "no-place");
	}

	/** Asserts that a run of {@link #aRequestAndThenAScript} started no node and sent no request. */
	private static void assertFailedBeforeTheFirstNode(Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes", Map.of("getTickets_1", NOT_STARTED, "script_1", NOT_STARTED));
		assertNoRequest();
	}

	/** The error has only the code and a message, thus no alias and no path. */
	private static void assertScriptNotSupported(Map<String, Object> error) {
		assertThat(error).containsOnlyKeys("code", "message").containsEntry("code", "script-not-supported");
		assertThat((String) error.get("message")).as("the message").isNotBlank();
	}

	private static void assertNoRequest() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	/**
	 * Makes the workflow for the default admin with a workflow name of its own, and gives its key. Each URL with the host
	 * {@code api.example.com} gets the address of the external system.
	 */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	/** Starts the workflow, whose run waits at first, and gives the run ID. */
	private String start(String key) {
		MvcTestResult start = RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);
		RunAssertions.assertWaiting(start);
		return RunRequests.runOf(start);
	}

	/** @return the state of each node by its alias */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> statesOf(Map<String, Object> run) {
		Map<String, Object> states = new LinkedHashMap<>();
		((Map<String, Map<String, Object>>) run.get("nodes")).forEach((alias, node) -> states.put(alias, node.get("state")));
		return states;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> errorsOf(Map<String, Object> run) {
		return (List<Map<String, Object>>) run.get("errors");
	}

}
