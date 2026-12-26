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
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A save accepts a script, but the engine of core cannot run one yet. So a run of a workflow with a script fails before
 * its first request.
 * <ul>
 * <li>The engine examines each script again at the start of a run, because a script can become incorrect after its save.
 * The run record then shows each mistake at its place: {@code secret-place} at an input, {@code script-syntax} at a code,
 * with the line, and {@code script-outside-limits} at a code that needs more memory than the setting permits.</li>
 * <li>For scripts without a mistake, the run record shows the code {@code script-not-supported}. This reason is for the
 * full run, so it has no alias and no path.</li>
 * <li>Each node shows {@code not-started}, also a node before the script, and the external system gets no request.</li>
 * <li>The run record and the application log hold no text of the script.</li>
 * <li>After a change that removes the script, the next run of the same workflow is completed.</li>
 * </ul>
 * The response to the start shows the run record from before the engine got the run, so each test reads the run record
 * after the end of the run. The clock of the application does not move. The default admin of the setup makes and starts
 * each workflow.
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
	@ExtendWith(OutputCaptureExtension.class)
	void readGivesTheFailedRunWithoutAStartedNodeAndWithoutATextOfTheScriptWhenALaterNodeIsAScript(
			CapturedOutput output) {
		String hidden = "hidden" + UUID.randomUUID();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("script_1", """
				{ "type": "script", "inputs": { "title": "{#getTickets_1.rs.body.$.title}", "team": "HIDDEN" },
				  "code": "return { text: title + ' of HIDDEN' };" }
				""".replace("HIDDEN", hidden));
		nodes.put("notify_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/messages",
				  "request": { "body": { "text": "{#script_1.result.$.text}" } } }
				""");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(make(WorkflowFixture.withNodes(nodes))));

		assertThat(failed).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("nodes",
					Map.of("getTickets_1", NOT_STARTED, "script_1", NOT_STARTED, "notify_1", NOT_STARTED));
		assertThat(errorsOf(failed)).as("the errors")
			.singleElement()
			.satisfies(RunScriptIntegrationTest::assertScriptNotSupported);
		assertNoRequest();
		assertThat(failed.toString()).as("the run record").doesNotContain(hidden);
		assertThat(output.getAll()).as("the application log").doesNotContain(hidden);
	}

	@Test
	void readGivesTheFailedRunWithoutAStartedNodeWhenTheConditionOfALaterIfIsAScript() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("if_1", """
				{ "type": "if", "condition": { "$oc_script": {
				  "inputs": { "id": "{#getTickets_1.rs.body.$.id}" }, "code": "return id > 9000;" } } }
				""");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(make(WorkflowFixture.withNodes(nodes))));

		assertThat(failed).as("the run record").containsEntry("state", "failed")
			.containsEntry("startedAt", null)
			.containsEntry("nodes", Map.of("getTickets_1", NOT_STARTED, "if_1", NOT_STARTED));
		assertThat(errorsOf(failed)).as("the errors")
			.singleElement()
			.satisfies(RunScriptIntegrationTest::assertScriptNotSupported);
		assertNoRequest();
	}

	/** The script gives a value in the body of {@code notify_1}, a node in a branch of a Parallel in the LOOP. */
	@Test
	void readGivesTheErrorsOfTheScriptAndOfTheLoopWhenAFieldOfANodeInTheLoopIsAScript() {
		ObjectNode workflow = WorkflowFixture.withEachBlock();
		WorkflowFixture.setRequestBody(workflow, "notify_1", """
				{ "text": { "$oc_script": { "code": "return 'CI';" } } }
				""");

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(make(workflow)));

		assertThat(failed).as("the run record").containsEntry("state", "failed").containsEntry("startedAt", null);
		assertThat(errorsOf(failed)).as("the errors")
			.satisfiesExactlyInAnyOrder(RunScriptIntegrationTest::assertScriptNotSupported,
					error -> assertThat(error).containsEntry("code", "loop-not-supported").containsEntry("alias", "loop_1"));
		assertNoRequest();
	}

	/** The body of the third node holds the script of the first run. A text then takes the place of the script. */
	@Test
	void readGivesTheCompletedRunWhenAChangeRemovedTheOnlyScriptAfterAFailedRun() {
		ObjectNode workflow = WorkflowFixture.withASequence();
		WorkflowFixture.setRequestBody(workflow, "notify_1", """
				{ "text": { "$oc_script": { "code": "return 'CI';" } } }
				""");
		String key = make(workflow);
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(key));
		assertThat(errorsOf(failed)).as("the errors of the run with the script")
			.singleElement()
			.satisfies(RunScriptIntegrationTest::assertScriptNotSupported);
		assertNoRequest();
		assertThat(WorkflowRequests.patch(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key, "\"1\"", """
				[ { "op": "replace", "path": "/draft/nodes/notify_1/request/body/text",
				    "value": "$oc_script {#createCI_1.rs.body.$.id}" } ]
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
	 * scripts together have an eighth of the memory of the process, so a script of this test has 64 MB then.
	 */
	@Test
	void readGivesScriptOutsideLimitsOnlyAfterTheChangeWhenAnAdminSetsLessMemoryForAScript() {
		String key = make(aRequestAndThenAScript("{}", "return 5;"));
		StoredWorkflows.setField(mongo, key, "nodes.script_1.code", "return [" + "/\\p{L}/u,".repeat(2_000) + "];");

		Map<String, Object> withTheDefault = RunRequests.awaitTheEnd(mvc, start(key));
		SettingsRequests.set(mvc, "runs.max-script-memory-mb", "32");
		Map<String, Object> withTheNewLimit = RunRequests.awaitTheEnd(mvc, start(key));

		assertThat(errorsOf(withTheDefault)).as("the errors with the default of the setting")
			.singleElement()
			.satisfies(RunScriptIntegrationTest::assertScriptNotSupported);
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

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> errorsOf(Map<String, Object> run) {
		return (List<Map<String, Object>>) run.get("errors");
	}

}
