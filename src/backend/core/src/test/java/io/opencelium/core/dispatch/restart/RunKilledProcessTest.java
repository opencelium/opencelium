package io.opencelium.core.dispatch.restart;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.CoreApplication;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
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

/// The host kills the process of core during 3 runs. Only a real process shows what is on the disk at this moment. The process
/// of the test class gives no turn, so the killed process takes the runs from the database that both share.
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunKilledProcessTest {

	/// The start of a JVM with core, and then the turn of a run.
	private static final Duration LONGEST_START = Duration.ofSeconds(60);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@TempDir
	private Path outputs;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunKilledProcessTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	private Process process;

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
	void holdTheSecondNodeOfEachRunAndTheSecondRoundOfTheLoop() {
		external.server().stubFor(any(anyUrl()).willReturn(okJson("""
				{ "id": 4711, "title": "Printer", "result": [ { "id": 1 }, { "id": 2 }, { "id": 3 } ] }""")));
		external.holdAnswersTo("/cis");
		external.holdAnswersTo("/objects");
		external.holdAnswersTo("/objects/2");
	}

	@AfterEach
	void killTheProcess() throws InterruptedException {
		if (process != null) {
			kill();
		}
		external.release();
	}

	/// The `POST` of the LOOP has a repeat, so the next process sends it again with the values from the disk.
	@Test
	void theNextProcessCompletesTheRunsWithTheOpenGetAndTheOpenLoopAndFailsTheRunWithTheOpenPostWhenTheHostKillsIt()
			throws InterruptedException {
		Path files = CoreStartup.dataDirectoryOfAnotherInstance(dataDir);
		process = startCoreIn(files);
		String withAGet = RunRequests.makeAndStart(mvc, withAGetAsTheSecondNode(), external);
		String withAPost = RunRequests.makeAndStart(mvc, withAPostAsTheSecondNode(), external);
		awaitTheRequests(1, "/cis");
		String withALoop = RunRequests.makeAndStart(mvc, withAPostInALoop(), external);
		awaitTheRequests(1, "/objects");
		awaitTheRequests(1, "/objects/2");

		kill();
		external.release();
		process = startCoreIn(files);

		awaitTheRequests(2, "/cis");
		assertThat(RunRequests.awaitTheEnd(mvc, withAGet)).as("the run with the open GET")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of())
			.containsEntry("restarts", 1);
		assertThat(singleErrorOf(RunRequests.awaitTheEnd(mvc, withAPost))).as("the error of the run with the open POST")
			.containsEntry("code", "request-lost")
			.containsEntry("alias", "createCI_1");
		Map<String, Object> ofTheLoop = RunRequests.awaitTheEnd(mvc, withALoop);
		assertThat(ofTheLoop).as("the run with the open LOOP")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of())
			.containsEntry("restarts", 1);
		assertThat(nodesOf(ofTheLoop).get("loop_1")).as("the LOOP")
			.containsEntry("rounds", Map.of("total", 3, "ended", 3));
		assertThat(nodesOf(ofTheLoop).get("createCI_1")).as("the node in the LOOP").containsEntry("repeats", 1);
		await().during(Duration.ofSeconds(2))
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(List.of("/tickets", "/cis", "/messages", "/objects", "/reports"))
				.extracting(external::numberOfRequestsTo)
				.as("the requests of the 2 processes to /tickets, /cis, /messages, /objects and /reports")
				.containsExactly(3, 2, 1, 1, 0));
		assertThat(List.of("/objects/1", "/objects/2", "/objects/3", "/closed", "/summaries"))
			.extracting(external::numberOfRequestsTo)
			.as("the requests of the LOOP to /objects/1, /objects/2, /objects/3 and /closed, and the one after it")
			.containsExactly(1, 2, 1, 3, 1);
		external.server()
			.verify(2, postRequestedFor(urlPathEqualTo("/objects/2")).withRequestBody(equalToJson("{ \"round\": 1 }")));
		external.server()
			.verify(1, postRequestedFor(urlPathEqualTo("/summaries"))
				.withRequestBody(equalToJson("{ \"cis\": [ 4711, 4711, 4711 ] }")));
		external.server()
			.verify(1, postRequestedFor(urlPathEqualTo("/messages"))
				.withRequestBody(equalToJson("{ \"text\": \"Printer 4711\" }")));
		assertThat(output()).as("the output of the 2 processes").doesNotContain("Printer");
	}

	private static ObjectNode withAGetAsTheSecondNode() {
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject("/draft/nodes/createCI_1")
			.put("method", "GET")
			.put("url", "https://api.example.com/cis")
			.remove("request");
		WorkflowFixture.setRequestBody(workflow, "notify_1",
				"{ \"text\": \"{#getTickets_1.rs.body.$.title} {#createCI_1.rs.body.$.id}\" }");
		return workflow;
	}

	private static ObjectNode withAPostAsTheSecondNode() {
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject("/draft/nodes/notify_1").put("url", "https://api.example.com/reports");
		return workflow;
	}

	private static ObjectNode withAPostInALoop() {
		ObjectNode workflow = WorkflowFixture.withALoop();
		ObjectNode createCI = workflow.withObject("/draft/nodes/createCI_1");
		createCI.withObject("/retry").put("maxAttempts", 3).put("delaySeconds", 1);
		createCI.withObject("/request/body").remove("title");
		workflow.withObject("/draft/nodes/notify_1").put("url", "https://api.example.com/closed");
		workflow.withObject("/draft/nodes/sendReport_1").put("url", "https://api.example.com/summaries");
		return workflow;
	}

	/// The process gets no variable of the developer's shell. The URI can have a password, so it is not in the arguments, which
	/// each user of the host can read.
	private Process startCoreIn(Path files) {
		ProcessBuilder core = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-Xmx512m", "-Duser.home=" + outputs, CoreApplication.class.getName(),
				CoreStartup.arg(OpenCeliumProperties.DATA_DIR, files.toString()), CoreStartup.arg("server.port", "0"),
				CoreStartup.arg("server.address", HttpCalls.SERVER_ADDRESS));
		core.environment().clear();
		core.environment().put("CLASSPATH", System.getProperty("java.class.path"));
		core.environment().put("SPRING_MONGODB_URI", LocalMongo.uriFor(RunKilledProcessTest.class));
		core.directory(outputs.toFile());
		core.redirectErrorStream(true);
		core.redirectOutput(ProcessBuilder.Redirect.appendTo(outputFile().toFile()));
		try {
			return core.start();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private void kill() throws InterruptedException {
		assertThat(process.destroyForcibly().waitFor(LONGEST_WAIT.toSeconds(), TimeUnit.SECONDS))
			.as("the end of the killed process")
			.isTrue();
	}

	private void awaitTheRequests(int number, String path) {
		await().atMost(LONGEST_START)
			.failFast(() -> assertThat(process.isAlive()).as(() -> "The process ended. Its output:\n" + output()).isTrue())
			.untilAsserted(
					() -> assertThat(external.numberOfRequestsTo(path)).as("the requests to %s", path).isEqualTo(number));
	}

	private Path outputFile() {
		return outputs.resolve("output.txt");
	}

	private String output() {
		try {
			return Files.readString(outputFile());
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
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
