package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 1 core process executes 50 runs at the same time. An admin gives it 50 places, and an OpenCelium user starts a workflow
 * with 1 request 51 times. The external system answers only after the test saw 50 open requests at the same time, so each of
 * these runs is open then. The last run waits for a place. After the answers, each of the 51 runs is completed.
 * <p>
 * The runs are small. The test shows that no other limit of core stops a run before the 50 places do, and it measures neither
 * the time nor the memory. The clock is the clock of the application.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class FiftyOpenRunsTest {

	private static final int PLACES = 50;

	/** Each open request needs 1 thread of the external system until its answer, and the server needs some for itself. */
	private static final int THREADS_OF_THE_EXTERNAL_SYSTEM = 100;

	/** Less than the longest hold of an answer. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(20);

	/** In this time, core would give the last run a turn. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	private static final String TICKETS = "/tickets";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, FiftyOpenRunsTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem(THREADS_OF_THE_EXTERNAL_SYSTEM);
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("{ \"id\": 4711 }")));
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@Test
	void eachRunIsCompletedWhen50RunsAreOpenTogetherAndAnotherOneWaits() {
		SettingsRequests.set(mvc, "runs.max-parallel", String.valueOf(PLACES));
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, admin, aWorkflow()));
		external.holdAnswersTo(TICKETS);

		List<String> runs = Stream.generate(() -> RunRequests.runOf(RunRequests.start(mvc, admin, workflow)))
			.limit(PLACES)
			.toList();
		await().atMost(LONGEST_WAIT).untilAsserted(() -> assertThat(numberOfTheRequests()).isEqualTo(PLACES));
		String last = RunRequests.runOf(RunRequests.start(mvc, admin, workflow));

		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(numberOfTheRequests()).as("the open requests").isEqualTo(PLACES));
		assertThat(read(admin, last)).as("the last run").containsEntry("state", "waiting");
		external.release();
		assertCompletes(admin, last);
		assertThat(runs).allSatisfy(run -> assertCompletes(admin, run));
		assertThat(numberOfTheRequests()).as("the requests of all runs").isEqualTo(PLACES + 1);
	}

	private static int numberOfTheRequests() {
		return external.server().findAll(anyRequestedFor(urlPathEqualTo(TICKETS))).size();
	}

	private void assertCompletes(String sessionJwt, String run) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(
					() -> assertThat(read(sessionJwt, run)).as("the run record").containsEntry("state", "completed"));
	}

	private Map<String, Object> read(String sessionJwt, String run) {
		MvcTestResult read = RunRequests.read(mvc, sessionJwt, run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	private static String aWorkflow() {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), TICKETS)).put("name", "Sync tickets").toString();
	}

}
