package io.opencelium.core.dispatch.restart;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fixture.DataDirectoryFiles;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertSavedDataNotUsable;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A core instance crashes while the `GET` request of the second node is open, and its saved data changes before its next start.
/// Without this change, the next process sends this request again and completes the run. The application of the test class only
/// reads the run records, because 2 runs of another workflow have its turns.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunSavedDataIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// In this time, an instance that wrongly continues the run sends its request.
	private static final Duration TIME_OF_A_WRONG_REQUEST = Duration.ofSeconds(2);

	private static final String CIS = "/cis";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunSavedDataIntegrationTest.class, () -> dataDir);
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

	@Autowired
	RecordedJobMessages jobMessages;

	private CoreInstance instance;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void startAnInstanceThatGetsEachRun() {
		CLOCK.set(START);
		StoredRuns.removeEach(mongo);
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711, \"title\": \"Printer\" }")));
		external.holdAnswersTo(CIS);
		RunRequests.holdTheTurns(mvc, jobMessages);
		instance = new CoreInstance(CLOCK, dataDir, RunSavedDataIntegrationTest.class);
	}

	@AfterEach
	void endTheInstanceTheRequestsAndTheHold() {
		instance.close();
		external.release();
		jobMessages.letGo();
	}

	/// The workflow lets its second run wait for the end of the first one.
	@ParameterizedTest(name = "the working file {0}")
	@MethodSource("changesOfTheFile")
	void startFailsTheOpenRunWithSavedDataNotUsableAndStartsTheWaitingRunWhenTheProcessCannotUseItsWorkingFile(
			ChangeOfTheFile change, CapturedOutput output) throws Exception {
		ObjectNode workflow = WorkflowFixture.withAGetAsTheSecondNode();
		workflow.putObject("settings").put("secondStart", "wait");
		String run = startUntilTheOpenRequest(workflow, 1);
		String waiting = RunRequests.runOf(RunRequests.start(instance.mvc(),
				LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), StoredRuns.find(mongo, run).getString("workflowKey")));
		instance.crash();
		external.holdNoLaterAnswerTo(CIS);
		change.applyTo(workingFile());
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		assertSavedDataNotUsable(failed, "createCI_1");
		assertThat(failed).as("the run record")
			.containsEntry("endedAt", "2030-01-02T02:00:00Z")
			.containsEntry("restarts", 0);
		assertHasTheFinishedNode(failed);
		assertThat(RunRequests.awaitTheEnd(mvc, waiting)).as("the run that waited")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of());
		assertRequests(2, 2, 1);
		assertThat(output.getAll()).as("the application log").doesNotContain("Printer");
	}

	static Stream<Named<ChangeOfTheFile>> changesOfTheFile() {
		return Stream.of(Named.of("has another format number", file -> execute(file, "PRAGMA user_version = 2")),
				Named.of("is damaged", RunSavedDataIntegrationTest::damage), Named.of("is missing", file -> {
					execute(file, "PRAGMA wal_checkpoint(TRUNCATE)");
					Files.delete(file);
				}));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changesOf1Run")
	void startFailsOnlyTheRunWithTheDamagedDataAndCompletesTheOtherRunWhenTheFileHas2Runs(String change,
			CapturedOutput output) throws SQLException {
		String damaged = startUntilTheOpenRequest(WorkflowFixture.withAGetAsTheSecondNode(), 1);
		String other = startUntilTheOpenRequest(WorkflowFixture.withAGetAsTheSecondNode(), 2);
		instance.crash();
		external.holdNoLaterAnswerTo(CIS);
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + workingFile());
				PreparedStatement update = connection.prepareStatement(change)) {
			update.setString(1, damaged);
			assertThat(update.executeUpdate()).as("the damaged rows").isPositive();
		}
		CLOCK.set(START.plusSeconds(60));

		instance.start();

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, damaged);
		assertSavedDataNotUsable(failed, "createCI_1");
		assertHasTheFinishedNode(failed);
		assertThat(RunRequests.awaitTheEnd(mvc, other)).as("the other run")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of())
			.containsEntry("restarts", 1);
		assertRequests(2, 3, 1);
		assertThat(output.getAll()).as("the application log")
			.contains("The saved data of the run " + damaged + " is not usable")
			.doesNotContain("Printer");
	}

	static Stream<Named<String>> changesOf1Run() {
		return Stream.of(
				Named.of("the job message is damaged", "UPDATE run SET job_message = zeroblob(16) WHERE id = ?"),
				Named.of("the tenant is damaged", "UPDATE run SET tenant = 'a' || char(10) || 'me' WHERE id = ?"),
				Named.of("the tenant is another one", "UPDATE run SET tenant = 'globex' WHERE id = ?"),
				Named.of("a value is damaged", "UPDATE saved_value SET value = zeroblob(length(value)) WHERE run = ?"),
				Named.of("the state of the finished node is damaged",
						"UPDATE step SET state = 'damaged' WHERE run = ? AND state IS NOT NULL"));
	}

	/// The run record gets the state of the node later than the external system gets the request.
	private String startUntilTheOpenRequest(ObjectNode workflow, int requests) {
		String run = RunRequests.makeAndStart(instance.mvc(), workflow, external);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(nodesOf(RunRequests.readAsTheDefaultAdmin(mvc, run)).get("createCI_1"))
				.as("the node with the open request")
				.containsEntry("state", "running"));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(
					() -> assertThat(external.numberOfRequestsTo(CIS)).as("the requests to %s", CIS).isEqualTo(requests));
		return run;
	}

	private Path workingFile() {
		return DataDirectoryFiles.below(instance.files())
			.stream()
			.filter(file -> file.endsWith("runs.db"))
			.findFirst()
			.orElseThrow();
	}

	private static void execute(Path file, String sql) throws SQLException {
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
				Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	/// The side file goes first, because it still has the last writes of the crashed process.
	private static void damage(Path file) throws SQLException, IOException {
		execute(file, "PRAGMA wal_checkpoint(TRUNCATE)");
		byte[] bytes = Files.readAllBytes(file);
		Arrays.fill(bytes, bytes.length / 4, bytes.length, (byte) 0);
		Files.write(file, bytes);
	}

	private static void assertHasTheFinishedNode(Map<String, Object> run) {
		assertThat(nodesOf(run).get("getTickets_1")).as("the finished node")
			.containsEntry("state", "done")
			.containsEntry("statusCode", 200);
		assertThat(nodesOf(run)).as("the nodes").containsEntry("notify_1", Map.of("state", "not-started"));
	}

	private static void assertRequests(int toTickets, int toCis, int toMessages) {
		await().during(TIME_OF_A_WRONG_REQUEST)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(List.of("/tickets", CIS, "/messages")).extracting(external::numberOfRequestsTo)
				.as("the requests of the 2 processes to /tickets, /cis and /messages")
				.containsExactly(toTickets, toCis, toMessages));
	}

	private interface ChangeOfTheFile {

		void applyTo(Path file) throws SQLException, IOException;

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
