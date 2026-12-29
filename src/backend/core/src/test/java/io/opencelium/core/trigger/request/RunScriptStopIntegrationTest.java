package io.opencelium.core.trigger.request;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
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
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.awaitility.Awaitility.await;

/**
 * The owner of a workflow stops a run of it with {@code POST /api/runs/{run}/stop} while a script is open.
 * <ul>
 * <li>The open script comes to its end, and the run record shows {@code running} until then. After it, the run record shows
 * {@code stopped} and the username of the sender.</li>
 * <li>A script node with the open script shows {@code done}, and one whose script waits for its memory at the stop shows
 * {@code stopped}. A node with the open script in its body shows {@code stopped}.</li>
 * <li>The external system gets no request after the script, and a later node shows {@code not-started}.</li>
 * </ul>
 * The script engine of the application runs each script. A script works for 10 seconds, and the run record shows the
 * start of its node 2 seconds later at the latest, so the stop comes during the script.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunScriptStopIntegrationTest {

	private static final String CODE = "const end = Date.now() + 10000; while (Date.now() < end) { } return 'Printer';";

	/** The run record shows a change 2 seconds later at the latest, and the turn of the run comes before. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/** A script starts some milliseconds after the report of the start of its node, and later on a busy computer. */
	private static final Duration START_OF_A_SCRIPT = Duration.ofSeconds(3);

	private static final Duration LOOK_AT_AN_OPEN_RUN = Duration.ofSeconds(1);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunScriptStopIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private LoggedInUser owner;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	/** A slow computer must not end a script at its time limit. */
	@BeforeEach
	void resetTheSettingsAndTheExternalSystem() {
		mongo.getCollection("settings").deleteMany(new Document());
		SettingsRequests.set(mvc, "runs.max-script-seconds", "20");
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 9001 }")));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/**
	 * The setting is larger than an eighth of the memory of each test process, so a script gets all the memory that the
	 * scripts share. The other script then waits, and each of the 2 can be the first one.
	 */
	@Test
	void stopLetsTheOpenScriptNodeEndAndStartsNoWaitingScriptWhen2ScriptNodesNeedTheSameMemory() {
		SettingsRequests.set(mvc, "runs.max-script-memory-mb", "1000");
		String run = start("""
				{ "name": "NAME", "draft": {
				  "nodes": {
				    "parallel_1": { "type": "parallel" },
				    "script_1": { "type": "script", "code": "CODE" },
				    "script_2": { "type": "script", "code": "CODE" },
				    "createCI_1": { "type": "request", "method": "POST", "url": "URL/objects",
				                    "request": { "body": { "title": "{#script_1.result}" } } }
				  },
				  "order": [
				    { "alias": "parallel_1", "branches": [ [ { "alias": "script_1" } ], [ { "alias": "script_2" } ] ] },
				    { "alias": "createCI_1" }
				  ] } }""");
		awaitTheScriptOf(run, "script_1", "script_2");

		stop(run);

		assertStaysRunning(run);
		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertStoppedByTheOwner(stopped);
		Map<String, Object> states = statesOf(stopped);
		assertThat(List.of(states.get("script_1"), states.get("script_2"))).as("the states of the script nodes")
			.containsExactlyInAnyOrder("done", "stopped");
		assertThat(states).as("the states of the other nodes")
			.containsEntry("parallel_1", "done")
			.containsEntry("createCI_1", "not-started");
		assertNoRequest();
	}

	@Test
	void stopLetsTheOpenScriptEndAndSendsNoRequestWhenTheScriptGivesAValueOfTheBody() {
		String run = start("""
				{ "name": "NAME", "draft": {
				  "nodes": {
				    "createCI_1": { "type": "request", "method": "POST", "url": "URL/objects",
				                    "request": { "body": { "title": { "$oc_script": { "code": "CODE" } } } } },
				    "notify_1": { "type": "request", "method": "POST", "url": "URL/messages" }
				  },
				  "order": [ { "alias": "createCI_1" }, { "alias": "notify_1" } ] } }""");
		awaitTheScriptOf(run, "createCI_1");

		stop(run);

		assertStaysRunning(run);
		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);
		assertStoppedByTheOwner(stopped);
		assertThat(statesOf(stopped)).as("the states of the nodes")
			.isEqualTo(Map.of("createCI_1", "stopped", "notify_1", "not-started"));
		assertNoRequest();
	}

	/**
	 * Makes the workflow for the owner and starts it. Gives the run ID.
	 *
	 * @param workflow the JSON text with {@code NAME}, {@code CODE} and {@code URL} in place of the workflow name, of the code
	 *                 that works for 10 seconds, and of the URL of the external system without a path
	 */
	private String start(String workflow) {
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.replace("NAME", "Sync " + UUID.randomUUID())
					.replace("CODE", CODE)
					.replace("URL", external.url())));
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), key));
	}

	/** Returns when the run record shows an open run with these open nodes, and when 1 of them had time to start its script. */
	private void awaitTheScriptOf(String run, String... aliases) {
		await().during(START_OF_A_SCRIPT).atMost(LONGEST_WAIT.plus(START_OF_A_SCRIPT)).untilAsserted(() -> {
			Map<String, Object> open = RunRequests.readAsTheDefaultAdmin(mvc, run);
			assertThat(open).as("the run record").containsEntry("state", "running");
			assertThat(aliases).allSatisfy(alias -> assertThat(statesOf(open)).as("the states of the nodes")
				.containsEntry(alias, "running"));
		});
	}

	/** The engine gets the stop before the response. */
	private void stop(String run) {
		assertThat(RunRequests.stop(mvc, owner.sessionJwt(), run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
	}

	/** The run record shows an open run for 1 second, so the stop does not end the open script. */
	private void assertStaysRunning(String run) {
		await().during(LOOK_AT_AN_OPEN_RUN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record after the stop")
				.containsEntry("state", "running")
				.containsEntry("endedAt", null));
	}

	private void assertStoppedByTheOwner(Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("state", "stopped").containsEntry("errors", List.of());
		assertThat(run.get("stop")).as("the stop").asInstanceOf(MAP)
			.containsEntry("username", LoginRequests.usernameOf(mongo, owner));
	}

	private static void assertNoRequest() {
		assertThat(external.server().getAllServeEvents()).as("the requests to the external system").isEmpty();
	}

	/** @return the state of each node by its alias */
	private static Map<String, Object> statesOf(Map<String, Object> run) {
		Map<String, Object> states = new LinkedHashMap<>();
		nodesOf(run).forEach((alias, node) -> states.put(alias, node.get("state")));
		return states;
	}

}
