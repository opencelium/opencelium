package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * A start of core can fail in one of its last steps, for example when another process has its port. The process then ends,
 * and each run that got its turn before the failure would end with it, possibly after its first request. So core gives no
 * turn before the application is ready: a waiting run still waits after such a start, and the next start of core executes it.
 * <p>
 * The application of the test class only takes requests and reads. 2 runs of another workflow have its turns.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunQueueFailedStartTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	/** In this time, an instance gives a waiting run its turn when it looks into the run queue. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(2);

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunQueueFailedStartTest.class, () -> dataDir);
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

	@BeforeAll
	static void holdTheTurnsOfTheApplication(@Autowired MockMvcTester mvc, @Autowired RecordedJobMessages jobMessages) {
		RunRequests.holdTheTurns(mvc, jobMessages);
	}

	@AfterAll
	static void letTheTurnsGo(@Autowired RecordedJobMessages jobMessages) {
		jobMessages.letGo();
	}

	@Test
	void aWaitingRunGetsNoTurnFromAStartThatFailsAndItsTurnFromTheNextStart() {
		String waiting = startAWorkflow();
		RecordedJobMessages ofTheFailedStart = new RecordedJobMessages();

		assertThatThrownBy(() -> CoreStartup.failAtTheLastStepOfAnInstance(CLOCK, dataDir, uri(), ofTheFailedStart,
				() -> assertGivesNoTurn(ofTheFailedStart)))
			.as("the start").hasMessage(CoreStartup.FAILURE_OF_THE_LAST_STEP);

		Document stored = StoredRuns.find(mongo, waiting);
		assertThat(stored.getString("state")).as("the state of the run").isEqualTo("waiting");
		assertThat(stored.get("turnAt")).as("the turn of the run").isNull();

		RecordedJobMessages ofTheNextStart = new RecordedJobMessages();
		try (ConfigurableApplicationContext _ = CoreStartup.runAsAnInstance(CLOCK, dataDir, uri(), ofTheNextStart)) {
			assertThat(RunRequests.awaitTheEnd(mvc, waiting)).as("the run after the next start")
				.containsEntry("state", "completed");
		}
		assertThat(ofTheNextStart.runs()).as("the runs of the next start").containsExactly(waiting);
	}

	private static String uri() {
		return LocalMongo.uriFor(RunQueueFailedStartTest.class);
	}

	private static void assertGivesNoTurn(RecordedJobMessages jobMessages) {
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.runs()).as("the runs of the start that fails").isEmpty());
	}

	/** The run waits, because the application of the test class has no free turn. */
	private String startAWorkflow() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				WorkflowFixture.withoutARequest().put("name", "Wait " + UUID.randomUUID()).toString()));
		return RunRequests.runOf(RunRequests.start(mvc, sessionJwt, workflow));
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
