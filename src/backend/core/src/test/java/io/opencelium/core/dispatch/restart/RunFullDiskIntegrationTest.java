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
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.execution.testsupport.fake.DiskWithoutWrites;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static io.opencelium.core.testsupport.assertion.RunAssertions.errorsOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/// The disk of a core instance gets full while the instance runs, and an operator frees it later. The application of the test
/// class only reads the run records, because 2 runs of another workflow have its turns.
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RunFullDiskIntegrationTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// Longer than the time between 2 looks into the run queue, so an instance that wrongly gives a turn does it in this time.
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(5);

	private static final String CIS = "/cis";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunFullDiskIntegrationTest.class, () -> dataDir);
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

	private DiskWithoutWrites disk;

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
		StoredRuns.removeEach(mongo);
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(okJson("{ \"id\": 4711, \"title\": \"Printer\" }")));
		RunRequests.holdTheTurns(mvc, jobMessages);
		instance = new CoreInstance(CLOCK, dataDir, RunFullDiskIntegrationTest.class);
	}

	@AfterEach
	void freeTheDiskAndEndTheInstanceTheRequestsAndTheHold() {
		if (disk != null) {
			disk.close();
		}
		instance.close();
		external.release();
		jobMessages.letGo();
	}

	@Test
	void theOpenRunFailsWithSavedDataNotUsableAndTheNextRunWaitsForFreeSpaceWhenTheDiskGetsFullDuringTheRun(
			CapturedOutput output) {
		external.holdAnswersTo(CIS);
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withAGetAsTheSecondNode(), external);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(external.numberOfRequestsTo(CIS)).as("the requests to %s", CIS).isEqualTo(1));
		disk = DiskWithoutWrites.refuseEachWrite();
		external.releaseAnswersTo(CIS);

		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);

		assertThat(failed).as("the run record").containsEntry("state", "failed");
		assertThat(errorsOf(failed)).as("the errors of the run")
			.extracting(error -> error.get("code"), error -> error.get("alias"))
			.contains(tuple("saved-data-not-usable", null))
			.doesNotContain(tuple("internal-error", null), tuple("internal-error", "createCI_1"));
		assertThat(nodesOf(failed).get("getTickets_1")).as("the finished node").containsEntry("state", "done");
		assertThat(external.numberOfRequestsTo("/messages")).as("the requests of the failed run to /messages").isZero();
		assertThat(output.getAll()).as("the application log with the cause").contains("SQLITE_IOERR");

		assertWaitsUntilTheDiskHasFreeSpace();
		assertThat(output.getAll()).as("the application log").doesNotContain("Printer");
	}

	/// No run is open, so no write failed before the turn of this run.
	@Test
	void theRunWaitsForFreeSpaceAndCompletesWhenTheDiskIsFullBeforeItsStart() {
		disk = DiskWithoutWrites.refuseEachWrite();

		assertWaitsUntilTheDiskHasFreeSpace();
	}

	private void assertWaitsUntilTheDiskHasFreeSpace() {
		String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(TIME_OF_A_WRONG_TURN.plus(LONGEST_WAIT))
			.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run on the full disk")
				.containsEntry("state", "waiting"));

		disk.close();

		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run with free space again")
			.containsEntry("state", "completed")
			.containsEntry("errors", List.of());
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
