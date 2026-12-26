package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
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
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The run record shows why a script of a script node failed. The run is then failed, and the request after the script node
 * does not go out.
 * <ul>
 * <li>Code that stops with an error gives {@code script-failed} with the error name and the line in the code. Without a line
 * of the script engine, the error does not have this field. A name that the code made gives {@code Error}.</li>
 * <li>Code without a {@code return} gives {@code wrong-result}, but {@code return null;} gives {@code null} to the next
 * node.</li>
 * <li>Code above a limit gives {@code above-limit}, and the message has the setting key and the limit. Another run is
 * completed while a script has no end.</li>
 * </ul>
 * The external system answers with a ticket, whose title each script reads. The default admin of the setup makes and starts each
 * workflow, and each test reads the run record after the end of the run. {@link RunScriptIntegrationTest} has the correct
 * scripts, and {@link RunScriptLogTest} has the protection of the values in the application log.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunScriptErrorIntegrationTest {

	private static final String NODE = "/draft/nodes/script_1";

	private static final String MESSAGES = "/messages";

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunScriptErrorIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final String title = "Title-" + UUID.randomUUID();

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
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 9001 }")));
		external.server().stubFor(get(urlPathEqualTo("/tickets"))
			.willReturn(okJson("{ \"id\": 4711, \"title\": \"" + title + "\" }")));
	}

	@Test
	void readGivesScriptFailedWithTheErrorNameAndTheLineWhenTheCodeReadsAFieldOfNull() {
		Map<String, Object> failed = runOf("const count = 5;\n\nnull.x;");

		assertFailedAtTheScript(failed);
		assertThat(singleErrorOf(failed)).as("the error")
			.containsOnlyKeys("alias", "path", "code", "line", "error", "message")
			.containsEntry("alias", "script_1")
			.containsEntry("path", NODE)
			.containsEntry("code", "script-failed")
			.containsEntry("error", "TypeError")
			.containsEntry("line", 3);
	}

	@Test
	void readGivesScriptFailedWithoutALineWhenTheCodeHasTooManyCallsInEachOther() {
		Map<String, Object> failed = runOf("function call() { return 1 + call(); }\nreturn call();");

		assertFailedAtTheScript(failed);
		assertThat(singleErrorOf(failed)).as("the error")
			.containsOnlyKeys("alias", "path", "code", "error", "message")
			.containsEntry("path", NODE)
			.containsEntry("code", "script-failed")
			.containsEntry("error", "RangeError");
	}

	@Test
	void readGivesTheNameErrorAndNoValueOfTheRunWhenTheCodePutsTheTitleIntoItsError() {
		Map<String, Object> failed = runOf("""
				const failure = new TypeError(title);
				failure.name = title;
				throw failure;""");

		assertFailedAtTheScript(failed);
		assertThat(singleErrorOf(failed)).as("the error")
			.containsEntry("code", "script-failed")
			.containsEntry("error", "Error");
		assertThat(failed.toString()).as("the run record").doesNotContain(title);
	}

	@Test
	void readGivesWrongResultOnlyWhenTheCodeHasNoReturn() {
		Map<String, Object> withoutReturn = runOf("const count = title.length;");
		assertFailedAtTheScript(withoutReturn);

		Map<String, Object> withNull = runOf("const count = title.length;\nreturn null;");

		assertThat(withNull).as("the run record of the code that returns null").containsEntry("state", "completed");
		external.server().verify(1, postRequestedFor(urlPathEqualTo(MESSAGES)).withRequestBody(equalToJson("""
				{ "result": null }""")));
		assertThat(singleErrorOf(withoutReturn)).as("the error of the code without a return")
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "script_1")
			.containsEntry("path", NODE)
			.containsEntry("code", "wrong-result");
	}

	/**
	 * The script works for 4 seconds, and the run record shows its start 2 seconds later at the latest. The other run needs
	 * only some milliseconds.
	 */
	@Test
	void readGivesAboveLimitWithTheTimeSettingAndCompletesAnotherRunWhenTheCodeHasNoEnd() {
		SettingsRequests.set(mvc, "runs.max-script-seconds", "4");
		String withoutAScript = make(WorkflowFixture.withASequence());
		String endless = start(make(aScriptBetween2Requests("while (true) { }")));
		await().atMost(LONGEST_WAIT).untilAsserted(() -> assertTheScriptWorks(endless));

		Map<String, Object> other = RunRequests.awaitTheEnd(mvc, start(withoutAScript));

		assertTheScriptWorks(endless);
		assertThat(other).as("the other run").containsEntry("state", "completed");
		external.server().resetRequests();
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, endless);
		assertFailedAtTheScript(failed);
		assertAboveLimit(failed, "runs.max-script-seconds", "4");
	}

	/** An eighth of the memory of each test process is more than 32 MB, so the setting is the limit. */
	@Test
	void readGivesAboveLimitWithTheMemorySettingWhenTheCodeFillsItsMemory() {
		SettingsRequests.set(mvc, "runs.max-script-memory-mb", "32");

		Map<String, Object> failed = runOf(
				"const titles = [];\nwhile (true) { titles.push(title.repeat(100) + titles.length); }");

		assertFailedAtTheScript(failed);
		assertAboveLimit(failed, "runs.max-script-memory-mb", "32");
	}

	/** Asserts with 1 read that the run and its script node are open. */
	private void assertTheScriptWorks(String run) {
		Map<String, Object> open = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertThat(open).as("the run with the script").containsEntry("state", "running");
		assertThat(nodesOf(open).get("script_1")).as("the script node").containsEntry("state", "running");
	}

	/** Asserts that only the request before the script node went out, and that the run failed at the script node. */
	private static void assertFailedAtTheScript(Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
		Map<String, Object> states = new LinkedHashMap<>();
		nodesOf(run).forEach((alias, node) -> states.put(alias, node.get("state")));
		assertThat(states).as("the states of the nodes")
			.isEqualTo(Map.of("getTickets_1", "done", "script_1", "failed", "notify_1", "not-started"));
		external.server().verify(0, postRequestedFor(urlPathEqualTo(MESSAGES)));
	}

	/** @param limit the value of the limit, a number that the message must have as a full number */
	private static void assertAboveLimit(Map<String, Object> run, String settingKey, String limit) {
		Map<String, Object> error = singleErrorOf(run);
		assertThat(error).as("the error")
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "script_1")
			.containsEntry("path", NODE)
			.containsEntry("code", "above-limit");
		assertThat((String) error.get("message")).as("the message").contains(settingKey)
			.containsPattern("\\b" + limit + "\\b");
	}

	/** Makes a workflow with the code, starts it, and gives the run record after the end of the run. */
	private Map<String, Object> runOf(String code) {
		return RunRequests.awaitTheEnd(mvc, start(make(aScriptBetween2Requests(code))));
	}

	/**
	 * @param code the code of the script node {@code script_1}, whose input {@code title} is the title of the ticket
	 * @return a workflow with the raw request {@code getTickets_1}, then the script node, and then the raw request
	 *         {@code notify_1} with the result of the script in its body
	 */
	private static ObjectNode aScriptBetween2Requests(String code) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		nodes.put("script_1", """
				{ "type": "script", "inputs": { "title": "{#getTickets_1.rs.body.$.title}" }, "code": "CODE" }
				""".replace("CODE", code.replace("\n", "\\n")));
		nodes.put("notify_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/messages",
				  "request": { "body": { "result": "{#script_1.result?}" } } }
				""");
		return WorkflowFixture.withNodes(nodes);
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

}
