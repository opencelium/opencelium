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
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A core instance crashes during a round of a LOOP and starts again with its files. The run record has only sums for a LOOP, so
/// the engine gives core all states again, and a round that counts 2 times shows here. The open request is a `GET`, which goes
/// out again. The application of the test class only reads the run records, because 2 runs of another workflow have its turns.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunLoopRestartIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunLoopRestartIntegrationTest.class, () -> dataDir);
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
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{}")));
		instance = new CoreInstance(CLOCK, dataDir, RunLoopRestartIntegrationTest.class);
	}

	@AfterEach
	void endTheInstanceAndTheRequests() {
		instance.close();
		external.release();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void startCompletesTheRunAndExecutesEachFinishedRound1TimeWhenTheProcessCrashedInTheSecondRound(
			CapturedOutput output) {
		external.server().stubFor(any(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "result": [ { "id": 1, "title": "Printer" }, { "id": 2, "title": "Screen" }, { "id": 3, "title": "Mouse" } ] }
				""")));
		for (int ticket = 1; ticket <= 3; ticket++) {
			external.server()
				.stubFor(any(urlPathEqualTo("/objects/" + ticket)).willReturn(okJson("{ \"id\": " + (9000 + ticket) + " }")));
		}
		ObjectNode workflow = WorkflowFixture.withALoop();
		ObjectNode createCI = workflow.withObject("/draft/nodes/createCI_1").put("method", "GET");
		createCI.withObject("/request").remove("body");

		Map<String, Object> completed = completedAfterACrashDuring("/objects/2", workflow);

		assertThat(nodesOf(completed)).as("the nodes")
			.containsEntry("loop_1",
					Map.of("state", "done", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:01:00Z", "rounds",
							Map.of("total", 3, "ended", 3)))
			.containsEntry("createCI_1", executedInTheLoop(3))
			.containsEntry("notify_1", executedInTheLoop(3));
		assertThat(List.of("/tickets", "/objects/1", "/objects/2", "/objects/3", "/messages", "/reports"))
			.extracting(external::numberOfRequestsTo)
			.as("the requests to the tickets, to the objects 1, 2 and 3, to the messages and to the reports")
			.containsExactly(1, 1, 2, 1, 3, 1);
		for (int ticket = 1; ticket <= 3; ticket++) {
			assertRequestTo("/messages", "{ \"ticket\": " + ticket + " }");
		}
		assertRequestTo("/reports", "{ \"cis\": [ 9001, 9002, 9003 ] }");
		assertThat(output.getAll()).as("the application log").doesNotContain("Printer", "Screen", "Mouse");
	}

	/// The crash comes in the first inner round of the second outer round.
	@Test
	void startGivesTheSumsOfBothProcessesWhenTheProcessCrashedInALoopInALoop() {
		external.server().stubFor(any(urlPathEqualTo("/cis")).willReturn(okJson("""
				{ "result": [ { "name": "srv1", "ports": [ "eth0", "eth1" ] }, { "name": "srv2", "ports": [ "eth2" ] } ] }
				""")));
		ObjectNode workflow = WorkflowFixture.withALoopInALoop();
		ObjectNode createPort = workflow.withObject("/draft/nodes/createPort_1")
			.put("method", "GET")
			.put("url", "https://api.example.com/ports/:port");
		createPort.putObject("request").putObject("path").put("port", "{#loop_2.item}");

		Map<String, Object> completed = completedAfterACrashDuring("/ports/eth2", workflow);

		assertThat(nodesOf(completed).get("loop_1")).as("the outer LOOP")
			.containsEntry("state", "done")
			.containsEntry("rounds", Map.of("total", 2, "ended", 2));
		assertThat(nodesOf(completed).get("loop_2")).as("the inner LOOP")
			.containsEntry("state", "done")
			.containsEntry("executions", Map.of("running", 0, "done", 2, "failed", 0, "stopped", 0))
			.containsEntry("rounds", Map.of("total", 3, "ended", 3));
		assertThat(nodesOf(completed)).as("the nodes").containsEntry("createPort_1", executedInTheLoop(3));
		assertThat(List.of("/cis", "/ports/eth0", "/ports/eth1", "/ports/eth2")).extracting(external::numberOfRequestsTo)
			.as("the requests to the CIs and to the ports eth0, eth1 and eth2")
			.containsExactly(1, 1, 1, 2);
	}

	/// The external system holds the open request of the crashed process until the end of the test.
	private Map<String, Object> completedAfterACrashDuring(String path, ObjectNode workflow) {
		external.holdAnswersTo(path);
		String run = RunRequests.makeAndStart(instance.mvc(), workflow, external);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(external.numberOfRequestsTo(path)).as("the requests to %s", path).isEqualTo(1));
		instance.crash();
		external.holdNoLaterAnswerTo(path);
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc, run);
		assertThat(ended).as("the run record")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of())
			.containsEntry("restarts", 1)
			.containsEntry("startedAt", "2030-01-02T02:00:00Z")
			.containsEntry("endedAt", "2030-01-02T02:01:00Z");
		return ended;
	}

	private static Map<String, Object> executedInTheLoop(int times) {
		return Map.of("state", "done", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:01:00Z", "executions",
				Map.of("running", 0, "done", times, "failed", 0, "stopped", 0));
	}

	private static void assertRequestTo(String path, String body) {
		external.server().verify(1, postRequestedFor(urlPathEqualTo(path)).withRequestBody(equalToJson(body)));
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
