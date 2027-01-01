package io.opencelium.core.dispatch.watch;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.testsupport.CoreInstance;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.MongoRelay;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.RunAssertions.assertProcessEnded;
import static io.opencelium.core.testsupport.assertion.RunAssertions.nodesOf;
import static io.opencelium.core.testsupport.assertion.RunAssertions.singleErrorOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The process of a core instance ends without a planned stop while it executes a run.
 * <ul>
 * <li>While the process is alive, the run shows {@code running}, also when it is open for a longer time than the limit of a
 * lost run.</li>
 * <li>After the crash, the run shows {@code running} for 5 minutes. 6 minutes after the crash at the latest, it is failed
 * with {@code process-ended}. Each node with an open request is failed too, with an error of its own.</li>
 * <li>Another core instance on the same database executes no node of the run.</li>
 * <li>A stop of such a run comes after its end, so it gives the status code 409 and {@code run-ended}.</li>
 * <li>When the crashed instance starts again with its files, the run continues. An open {@code GET} goes out again. Each
 * other open request is lost: the run fails, and nothing goes out.</li>
 * </ul>
 * The application of the test class executes the run, or a {@link CoreInstance} when this instance starts again. A crash cuts
 * the process from its database, so it writes nothing after it, as a process that is gone. The clock of the instances moves
 * only when a test moves it. The run starts at 02:00:00.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunCrashIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/** The external system is in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/** The aliases of the 2 nodes in the branches are names of fields of a run record. */
	private static final String WORKFLOW = """
			{
			  "name": "Sync %s",
			  "draft": {
			    "nodes": {
			      "getTickets_1": { "type": "request", "method": "GET", "url": "%s/tickets" },
			      "parallel_1": { "type": "parallel" },
			      "state": { "type": "request", "method": "POST", "url": "%s/state" },
			      "nodes": { "type": "request", "method": "POST", "url": "%s/nodes" },
			      "notify_1": { "type": "request", "method": "POST", "url": "%s/messages" }
			    },
			    "order": [
			      { "alias": "getTickets_1" },
			      { "alias": "parallel_1", "branches": [ [ { "alias": "state" } ], [ { "alias": "nodes" } ] ] },
			      { "alias": "notify_1" }
			    ]
			  }
			}
			""";

	private static final MongoRelay RELAY = new MongoRelay();

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add(OpenCeliumProperties.DATA_DIR, () -> dataDir.toString());
		registry.add(BootstrapProperties.MONGODB_URI,
				() -> LocalMongo.uriThrough(RELAY.port(), RunCrashIntegrationTest.class));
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

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheExternalSystem() {
		CLOCK.set(START);
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(aResponse().withStatus(204)));
	}

	@AfterEach
	void endTheRequestsAndTheCrash() {
		external.release();
		RELAY.restore();
		jobMessages.letGo();
	}

	/**
	 * The run is failed 6 minutes after its last sign of life. This sign can be 1 minute old at the crash, so the run is
	 * failed between 5 and 6 minutes after the crash. The crash is at 02:07:29.
	 */
	@Test
	void readThroughTheNextInstanceGivesProcessEndedAndNoNodeStartsWhenTheProcessCrashedDuringTwoRequests() {
		external.holdAnswersTo("/state");
		external.holdAnswersTo("/nodes");
		String run = start(aWorkflow());
		awaitTheRequestTo("/state");
		awaitTheRequestTo("/nodes");
		// The start wrote the first sign of life. It is older than 1 minute at this time, so the process writes the next one.
		awaitASignOfLifeAt(run, "2030-01-02T02:01:01Z");
		awaitASignOfLifeAt(run, "2030-01-02T02:04:00Z");
		awaitASignOfLifeAt(run, "2030-01-02T02:06:30Z");
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run of the process that is alive")
			.containsEntry("state", "running");
		CLOCK.set(Instant.parse("2030-01-02T02:07:29Z"));
		RELAY.cut();

		try (ConfigurableApplicationContext next = CoreStartup.runAsAnInstance(CLOCK, dataDir,
				LocalMongo.uriFor(RunCrashIntegrationTest.class))) {
			MockMvcTester throughTheNextInstance = CoreStartup.mvcOf(next);
			CLOCK.set(Instant.parse("2030-01-02T02:12:28.999Z"));
			assertThat(RunRequests.readAsTheDefaultAdmin(throughTheNextInstance, run)).as("the run before the 5 minutes")
				.containsEntry("state", "running");

			CLOCK.set(Instant.parse("2030-01-02T02:13:29Z"));
			Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(throughTheNextInstance, run);
			assertProcessEnded(failed, "state", "nodes");
			assertThat(nodesOf(failed).get("getTickets_1")).as("the node before the crash").containsEntry("state", "done");
			assertThat(nodesOf(failed).get("parallel_1")).as("the Parallel").containsEntry("state", "done");
			assertThat(nodesOf(failed).get("notify_1")).as("the node after the crash")
				.isEqualTo(Map.of("state", "not-started"));

			await().during(Duration.ofSeconds(2))
				.atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(external.server().getAllServeEvents())
					.as("the requests to the external system")
					.hasSize(3));
			assertThat(RunRequests.readAsTheDefaultAdmin(throughTheNextInstance, run)).as("the later run record")
				.isEqualTo(failed);
		}
	}

	/** The run record is a copy of an ended run, in the state that a crash at 02:00:00 leaves. */
	@Test
	void stopGivesRunEndedAndDoesNotChangeTheRunWhenItsProcessCrashed6MinutesAgo() {
		String ended = start(aWorkflow());
		RunRequests.awaitTheEnd(mvc, ended);
		String run = StoredRuns.keepALostCopy(mongo, ended, "notify_1", START);
		CLOCK.set(Instant.parse("2030-01-02T02:06:00Z"));

		LoginRequests.assertProblem(RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run),
				HttpStatus.CONFLICT, "run-ended");

		Map<String, Object> failed = RunRequests.readAsTheDefaultAdmin(mvc, run);
		assertProcessEnded(failed, "notify_1");
		assertThat(failed).as("the run record after the stop").containsEntry("stop", null);
	}

	@Test
	void startWithTheFilesFailsTheRunWithRequestLostAndSendsNothingWhenAPostWasOpenAtTheCrash() {
		RunRequests.holdTheTurns(mvc, jobMessages);
		answerTheTicketAndTheCI();
		external.holdAnswersTo("/objects");

		try (CoreInstance instance = aNewInstance()) {
			String run = RunRequests.makeAndStart(instance.mvc(), WorkflowFixture.withASequence(), external);
			awaitTheRequestTo("/objects");
			startAgainAfterACrash(instance, "/objects");

			Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
			assertThat(failed).as("the run record").containsEntry("state", "failed");
			assertThat(singleErrorOf(failed)).as("the error of the run")
				.containsEntry("code", "request-lost")
				.containsEntry("alias", "createCI_1")
				.containsEntry("path", "/draft/nodes/createCI_1")
				.hasEntrySatisfying("message",
						message -> assertThat((String) message).contains("external system", "possibly")
							.doesNotContain("Printer", external.url()));
			assertThat(nodesOf(failed).get("getTickets_1")).as("the node before the crash").containsEntry("state", "done");
			assertThat(nodesOf(failed).get("createCI_1")).as("the node with the lost request")
				.containsEntry("state", "failed");
			assertThat(nodesOf(failed)).as("the nodes").containsEntry("notify_1", Map.of("state", "not-started"));
			await().during(Duration.ofSeconds(2))
				.atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertRequests(1, 1, 0));
		}
	}

	/** {@code notify_1} sends a value from before the crash and a value from after it. */
	@Test
	void startWithTheFilesSendsTheOpenRequestAgainAndCompletesTheRunWhenAGetWasOpenAtTheCrash() {
		RunRequests.holdTheTurns(mvc, jobMessages);
		answerTheTicketAndTheCI();
		external.holdAnswersTo("/objects");
		ObjectNode workflow = WorkflowFixture.withASequence();
		workflow.withObject("/draft/nodes/createCI_1").put("method", "GET").remove("request");
		WorkflowFixture.setRequestBody(workflow, "notify_1",
				"{ \"text\": \"{#getTickets_1.rs.body.$.title} {#createCI_1.rs.body.$.id}\" }");

		try (CoreInstance instance = aNewInstance()) {
			String run = RunRequests.makeAndStart(instance.mvc(), workflow, external);
			awaitTheRequestTo("/objects");
			startAgainAfterACrash(instance, "/objects");

			Map<String, Object> completed = RunRequests.awaitTheEnd(mvc, run);
			assertThat(completed).as("the run record")
				.containsEntry("state", "completed")
				.containsEntry("errors", List.of())
				.containsEntry("restarts", 1)
				.containsEntry("startedAt", "2030-01-02T02:00:00Z")
				.containsEntry("endedAt", "2030-01-02T02:01:00Z");
			assertThat(nodesOf(completed).get("getTickets_1")).as("the node before the crash")
				.isEqualTo(Map.of("state", "done", "startedAt", "2030-01-02T02:00:00Z", "endedAt", "2030-01-02T02:00:00Z",
						"statusCode", 200));
			assertRequests(1, 2, 1);
			external.server()
				.verify(1, postRequestedFor(urlPathEqualTo("/messages"))
					.withRequestBody(equalToJson("{ \"text\": \"Printer 9001\" }")));
		}
	}

	/** The external system holds its answer to the crashed process until the end of the test. */
	private static void startAgainAfterACrash(CoreInstance instance, String pathOfTheOpenRequest) {
		instance.crash();
		external.holdNoLaterAnswerTo(pathOfTheOpenRequest);
		CLOCK.set(START.plusSeconds(60));
		instance.start();
	}

	private static CoreInstance aNewInstance() {
		return new CoreInstance(CLOCK, dataDir, RunCrashIntegrationTest.class);
	}

	private static void answerTheTicketAndTheCI() {
		external.server().stubFor(any(urlPathEqualTo("/tickets")).willReturn(okJson("""
				{ "id": 4711, "title": "Printer" }""")));
		external.server().stubFor(any(urlPathEqualTo("/objects")).willReturn(okJson("{ \"id\": 9001 }")));
	}

	private static void assertRequests(int toTickets, int toObjects, int toMessages) {
		assertThat(List.of("/tickets", "/objects", "/messages")).extracting(external::numberOfRequestsTo)
			.as("the requests of the 2 processes to /tickets, /objects and /messages")
			.containsExactly(toTickets, toObjects, toMessages);
	}

	/** Moves the clock, and waits until the process wrote a sign of life at this time. */
	private void awaitASignOfLifeAt(String run, String time) {
		CLOCK.set(Instant.parse(time));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.signOfLifeOf(mongo, run)).as("the sign of life in the run record")
				.isEqualTo(Instant.parse(time)));
	}

	private static void awaitTheRequestTo(String path) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(1, anyRequestedFor(urlPathEqualTo(path))));
	}

	/** Makes the workflow for the default admin, with a workflow name of its own, and gives its key. */
	private String aWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				WORKFLOW.formatted(UUID.randomUUID(), external.url(), external.url(), external.url(), external.url())));
	}

	private String start(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	/** Puts the record of the job messages between core and the transport of the application of the test class. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
