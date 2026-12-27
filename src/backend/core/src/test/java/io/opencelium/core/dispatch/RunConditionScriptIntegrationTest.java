package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A script gives the condition of the IF in the workflow of {@link WorkflowFixture#withAnIfAndAParallel()}.
 * <ul>
 * <li>The run record shows the branch that the result selects. The node of the other branch shows {@code not-started}, and
 * the external system gets no request of it.</li>
 * <li>A script that returns a text gives {@code wrong-result}, and a script that stops with an error gives
 * {@code script-failed} with the line and the error name. Both errors are at the script in the condition. The run is then
 * failed, and no node of the 2 branches and no later node starts.</li>
 * </ul>
 * The script engine of the application runs each script. The external system gives the ticket 4711, whose title the
 * incorrect scripts read. The run record and the application log hold no value of a script. The default admin of the setup
 * makes and starts each workflow, and each test reads the run record after the end of the run.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunConditionScriptIntegrationTest {

	private static final String SCRIPT = "/draft/nodes/if_1/condition/$oc_script";

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunConditionScriptIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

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
	void resetTheExternalSystem() {
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 9001 }")));
		theTicketHasTheState("open");
	}

	@ParameterizedTest(name = "a ticket with the state {0}: {1}")
	@CsvSource({ "open, then, createCI_1, /objects, skipTicket_1, /skipped",
			"closed, else, skipTicket_1, /skipped, createCI_1, /objects" })
	void readGivesTheBranchAndOnlyItsNodeAsDoneWhenAScriptGivesTheConditionOfAnIf(String state, String branch,
			String executed, String pathOfExecuted, String other, String pathOfOther) {
		theTicketHasTheState(state);

		Map<String, Object> run = runWithTheCondition("""
				{ "inputs": { "ticket": "{#getTickets_1.rs.body}" },
				  "code": "const states = ['new', 'open'];\\nreturn states.includes(ticket.state);" }""");

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("if_1")).as("the IF").containsEntry("state", "done").containsEntry("branch", branch);
		assertThat(nodesOf(run).get(executed)).as("the node of the branch").containsEntry("state", "done");
		assertThat(nodesOf(run).get(other)).as("the node of the other branch").isEqualTo(NOT_STARTED);
		external.server().verify(1, postRequestedFor(urlPathEqualTo(pathOfExecuted)));
		external.server().verify(0, postRequestedFor(urlPathEqualTo(pathOfOther)));
	}

	@Test
	void readGivesWrongResultAtTheScriptAndNoLaterNodeWhenTheScriptOfTheConditionReturnsAText(CapturedOutput output) {
		Map<String, Object> run = runWithTheCondition("""
				{ "inputs": { "title": "{#getTickets_1.rs.body.$.title}" }, "code": "return title;" }""");

		assertThat(singleErrorOf(run)).as("the error")
			.containsOnlyKeys("alias", "path", "code", "message")
			.containsEntry("alias", "if_1")
			.containsEntry("path", SCRIPT)
			.containsEntry("code", "wrong-result");
		assertFailedAtTheIf(run);
		assertNoTitleIn(run, output);
	}

	/** The code has the error in line 3. */
	@Test
	void readGivesScriptFailedAtTheScriptAndNoLaterNodeWhenTheScriptOfTheConditionStopsWithAnError(
			CapturedOutput output) {
		Map<String, Object> run = runWithTheCondition("""
				{ "inputs": { "title": "{#getTickets_1.rs.body.$.title}" },
				  "code": "const text = title;\\n\\nnull.x;\\nreturn text === 'Printer';" }""");

		assertThat(singleErrorOf(run)).as("the error")
			.containsOnlyKeys("alias", "path", "code", "line", "error", "message")
			.containsEntry("alias", "if_1")
			.containsEntry("path", SCRIPT)
			.containsEntry("code", "script-failed")
			.containsEntry("line", 3)
			.containsEntry("error", "TypeError");
		assertFailedAtTheIf(run);
		assertNoTitleIn(run, output);
	}

	/** Asserts that the IF has no branch, that no later node started, and that only the request for the ticket went out. */
	private static void assertFailedAtTheIf(Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
		Map<String, Map<String, Object>> nodes = nodesOf(run);
		assertThat(nodes.get("getTickets_1")).as("the node before the IF").containsEntry("state", "done");
		assertThat(nodes.get("if_1")).as("the IF").containsEntry("state", "failed").doesNotContainKey("branch");
		assertThat(List.of("createCI_1", "skipTicket_1", "parallel_1", "notify_1", "archive_1", "closeTicket_1",
				"sendReport_1"))
			.allSatisfy(alias -> assertThat(nodes.get(alias)).as("the node %s", alias).isEqualTo(NOT_STARTED));
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").hasSize(1);
	}

	/** The incorrect scripts get the title as an input, and one of them returns it. */
	private void assertNoTitleIn(Map<String, Object> run, CapturedOutput output) {
		assertThat(run.toString()).as("the run record").doesNotContain(title);
		assertThat(output.getAll()).as("the application log").doesNotContain(title);
	}

	private void theTicketHasTheState(String state) {
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "id": 4711, "state": "%s", "title": "%s" }""".formatted(state, title))));
	}

	/**
	 * Makes the workflow for the default admin with a workflow name of its own, starts it, and gives the run record after the
	 * end of the run. Each URL with the host {@code api.example.com} gets the address of the external system.
	 *
	 * @param script the inputs and the code of the script that is the condition of {@code if_1}, as JSON
	 */
	private Map<String, Object> runWithTheCondition(String script) {
		ObjectNode workflow = WorkflowFixture.withAnIfAndAParallel().put("name", "Sync " + UUID.randomUUID());
		((ObjectNode) workflow.at("/draft/nodes/if_1")).put("condition", "SCRIPT");
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				workflow.toString()
					.replace("\"SCRIPT\"", "{ \"$oc_script\": " + script + " }")
					.replace("https://api.example.com", external.url())));
		MvcTestResult start = RunRequests.start(mvc, sessionJwt, key);
		RunAssertions.assertWaiting(start);
		return RunRequests.awaitTheEnd(mvc, RunRequests.runOf(start));
	}

}
