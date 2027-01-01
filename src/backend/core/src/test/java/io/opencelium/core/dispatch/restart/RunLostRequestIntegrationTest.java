package io.opencelium.core.dispatch.restart;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A core instance crashes while a `POST` of a node is open, and it starts again with its files. The fields `retry`, `onError` and
/// `split` of the node decide the effect of the lost request. The application of the test class only reads the run records, because
/// 2 runs of another workflow have its turns.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunLostRequestIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static final String CREATE_CI = "/draft/nodes/createCI_1";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunLostRequestIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	private CoreInstance instance;

	@BeforeAll
	static void startTheExternalSystemAndHoldTheTurnsOfTheApplication(@Autowired MockMvcTester mvc,
			@Autowired RecordedJobMessages jobMessages) {
		external = new FakeExternalSystem();
		RunRequests.holdTheTurns(mvc, jobMessages);
	}

	@AfterAll
	static void letTheTurnsGoAndStopTheExternalSystem(@Autowired RecordedJobMessages jobMessages) {
		jobMessages.letGo();
		external.close();
	}

	@BeforeEach
	void startAnInstance() {
		CLOCK.set(START);
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 9001 }")));
		external.server().stubFor(any(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "id": 4711, "title": "Printer",
				  "result": [ { "id": 1, "title": "Printer" }, { "id": 2, "title": "Printer" }, { "id": 3, "title": "Printer" } ] }
				""")));
		instance = new CoreInstance(CLOCK, dataDir, RunLostRequestIntegrationTest.class);
	}

	@AfterEach
	void endTheInstanceAndTheRequests() {
		instance.close();
		external.release();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void startSendsTheSameRequestAgainAndShows1RepeatWhenTheNodeHasARepeat(CapturedOutput output) {
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject(CREATE_CI + "/retry").put("maxAttempts", 3).put("delaySeconds", 1);

		Map<String, Object> run = endAfterACrashDuring("/objects", workflow);

		assertThat(run).as("the run record").containsEntry("state", "completed").containsEntry("errors", List.of());
		assertThat(nodesOf(run).get("createCI_1")).as("the node with the lost request")
			.containsEntry("state", "done")
			.containsEntry("repeats", 1);
		assertRequests(2, "/objects", "{ \"ticket\": 4711, \"title\": \"Ticket Printer\" }");
		assertRequests(1, "/messages", "{ \"text\": \"CI 9001\" }");
		assertThat(external.numberOfRequestsTo("/tickets")).as("the requests to /tickets").isEqualTo(1);
		assertThat(output.getAll()).as("the application log").doesNotContain("Printer");
	}

	/// The error names the second round. `sendReport_1` has no value of this round.
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void startStartsTheNextEntryOfTheRoundAndTheLaterRoundsWhenTheNodeHasAContinue(CapturedOutput output) {
		ObjectNode workflow = WorkflowFixture.withALoop();
		workflow.withObject(CREATE_CI).put("onError", "continue");

		Map<String, Object> run = endAfterACrashDuring("/objects/2", workflow);

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).as("the error of the run")
			.containsEntry("code", "request-lost")
			.containsEntry("alias", "createCI_1")
			.containsEntry("path", CREATE_CI)
			.containsEntry("round", List.of(1))
			.hasEntrySatisfying("message",
					message -> assertThat((String) message).contains("external system", "possibly")
						.doesNotContain("Printer", external.url()));
		assertThat(nodesOf(run).get("createCI_1")).as("the node with the lost request")
			.containsEntry("state", "failed")
			.containsEntry("executions", Map.of("running", 0, "done", 2, "failed", 1, "stopped", 0));
		assertThat(nodesOf(run).get("loop_1")).as("the LOOP")
			.containsEntry("state", "done")
			.containsEntry("rounds", Map.of("total", 3, "ended", 3));
		assertThat(List.of("/objects/1", "/objects/2", "/objects/3")).extracting(external::numberOfRequestsTo)
			.as("the requests to the objects 1, 2 and 3")
			.containsExactly(1, 1, 1);
		for (int ticket = 1; ticket <= 3; ticket++) {
			assertRequests(1, "/messages", "{ \"ticket\": " + ticket + " }");
		}
		assertRequests(1, "/reports", "{ \"cis\": [ 9001, null, 9001 ] }");
		assertThat(output.getAll()).as("the application log").doesNotContain("Printer");
	}

	/// The first request of the divided list is lost, and the 2 others go out.
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void startSendsTheLaterRequestsOfTheListWhenTheSplitHasAContinue(CapturedOutput output) {
		ObjectNode workflow = WorkflowFixture.withASequence();
		WorkflowFixture.setRequestBody(workflow, "createCI_1", "{ \"tickets\": \"{#getTickets_1.rs.body.$.result}\" }");
		workflow.withObject(CREATE_CI).put("onError", "continue");
		workflow.withObject(CREATE_CI + "/split").put("list", "$.tickets").put("maxItems", 1).put("onError", "continue");
		WorkflowFixture.setRequestBody(workflow, "notify_1", "{ \"cis\": \"{#createCI_1[*].rs.body.$.id}\" }");

		Map<String, Object> run = endAfterACrashDuring("/objects", workflow);

		assertThat(run).as("the run record").containsEntry("state", "completed");
		assertThat(singleErrorOf(run)).as("the error of the run")
			.containsEntry("code", "request-lost")
			.containsEntry("alias", "createCI_1")
			.containsEntry("request", 0);
		assertThat(nodesOf(run).get("createCI_1")).as("the divided node")
			.containsEntry("state", "failed")
			.containsEntry("requests", Map.of("total", 3, "done", 2, "failed", 1));
		for (int ticket = 1; ticket <= 3; ticket++) {
			assertRequests(1, "/objects", "{ \"tickets\": [ { \"id\": " + ticket + ", \"title\": \"Printer\" } ] }");
		}
		assertRequests(1, "/messages", "{ \"cis\": [ null, 9001, 9001 ] }");
		assertThat(output.getAll()).as("the application log").doesNotContain("Printer");
	}

	/// The external system holds the open request of the crashed process until the end of the test.
	private Map<String, Object> endAfterACrashDuring(String path, ObjectNode workflow) {
		external.holdAnswersTo(path);
		String run = RunRequests.makeAndStart(instance.mvc(), workflow, external);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(external.numberOfRequestsTo(path)).as("the requests to %s", path).isEqualTo(1));
		instance.crash();
		external.holdNoLaterAnswerTo(path);
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc, run);
		assertThat(ended).as("the run record").containsEntry("restarts", 1);
		return ended;
	}

	private static void assertRequests(int number, String path, String body) {
		external.server().verify(number, postRequestedFor(urlPathEqualTo(path)).withRequestBody(equalToJson(body)));
	}

	/// Puts the record of the job messages between core and the transport of the application of the test class.
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
