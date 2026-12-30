package io.opencelium.core.dispatch;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/// The second node of the run always gets the status code 503, and it waits 300 seconds before its next try. Each test
/// accepts only an end of the run that comes much earlier.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunRepeatStopIntegrationTest {

	private static final String OBJECTS = "/objects";

	/// The run record shows a change 2 seconds later at the latest, and the turn of the run comes before.
	private static final Duration LONGEST_START = Duration.ofSeconds(10);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunRepeatStopIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void answerEachRequest() {
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "id": 4711, "title": "Printer" }""")));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "error": "busy" }""").withStatus(503)));
	}

	@Test
	void stopEndsTheRunWithTheErrorOfTheLastTryAndNoRequestFollowsWhenANodeWaits() {
		String run = start(aSequenceWithARepeat());
		await().atMost(LONGEST_START).untilAsserted(() -> {
			assertThat(requestsTo(OBJECTS)).as("the requests before the wait").isEqualTo(1);
			assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("createCI_1")).as("the node in its wait")
				.containsEntry("state", "running");
		});

		assertThat(RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run)).as("the stop")
			.hasStatus(HttpStatus.ACCEPTED);
		Map<String, Object> stopped = RunRequests.awaitTheEnd(mvc, run);

		assertThat(stopped).as("the run record").containsEntry("state", "stopped");
		assertThat(singleErrorOf(stopped)).as("the error of the last try")
			.containsEntry("alias", "createCI_1")
			.containsEntry("path", "/draft/nodes/createCI_1")
			.containsEntry("code", "status-code")
			.containsEntry("statusCode", 503);
		assertTheNodeFailedInItsFirstWait(stopped);
	}

	@Test
	void readGivesRunTooLongAndTheErrorOfTheLastTryWhenTheLongestRunTimeOf5SecondsEndsDuringTheWait() {
		ObjectNode workflow = aSequenceWithARepeat();
		workflow.putObject("settings").put("maxDurationSeconds", 5);

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, start(workflow));

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(failed)).as("the errors of the run")
			.extracting(error -> error.get("code"), error -> error.get("alias"), error -> error.get("statusCode"))
			.containsExactly(tuple("run-too-long", null, null), tuple("status-code", "createCI_1", 503));
		assertTheNodeFailedInItsFirstWait(failed);
	}

	private static void assertTheNodeFailedInItsFirstWait(Map<String, Object> run) {
		assertThat(nodesOf(run).get("createCI_1")).as("the node after its wait")
			.containsEntry("state", "failed")
			.containsEntry("statusCode", 503)
			.doesNotContainKey("repeats");
		assertThat(nodesOf(run)).as("the nodes").containsEntry("notify_1", NOT_STARTED);
		assertThat(requestsTo(OBJECTS)).as("the requests after the end of the run").isEqualTo(1);
	}

	private static ObjectNode aSequenceWithARepeat() {
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject("/draft/nodes/createCI_1/retry").put("maxAttempts", 3).put("delaySeconds", 300);
		return workflow;
	}

	private String start(ObjectNode workflow) {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
		return RunRequests.runOf(RunRequests.start(mvc, sessionJwt, key));
	}

	private static int requestsTo(String path) {
		return external.server().findAll(anyRequestedFor(urlPathEqualTo(path))).size();
	}

}
