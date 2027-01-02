package io.opencelium.core.monitoring.record;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The wait of a run for its turn. A run starts to wait at 02:00, and the default of the setting
 * {@code runs.max-wait-minutes} gives it the latest start time 03:00. 1 millisecond before that time, a read gives the
 * waiting run of the start. From that time on, a read gives the state {@code failed}, the latest start time as the end of
 * the run, and 1 error with the code {@code start-too-late}, which names no node.
 * <ul>
 * <li>After a restart of core during the wait, the run starts, and it keeps the times of its start. A second application
 * context on the same database and with the same data directory is the core after the restart. It gives no turn at the latest
 * start time or later.</li>
 * <li>A change of the setting applies only to later runs: an earlier run keeps its latest start time.</li>
 * </ul>
 * 2 runs of another workflow have the turns of core during each test, so each run of a test waits without a turn. The clock
 * of the application moves only when a test moves it, so no test waits. The default admin of the setup starts and reads each
 * run. Each request logs it in again, because a session JWT ends before the latest start time.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunWaitIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final String MAX_WAIT = "runs.max-wait-minutes";

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunWaitIntegrationTest.class, () -> dataDir);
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

	/**
	 * Each test makes a workflow with the same workflow name for the same owner, and starts with the default setting. A run
	 * of another test would wait again at 02:00.
	 */
	@BeforeEach
	void resetTheClockRemoveTheDataOfAnotherTestAndHoldTheTurns() {
		CLOCK.set(START);
		StoredRuns.removeEach(mongo);
		mongo.getCollection(StoredWorkflows.COLLECTION).deleteMany(new Document());
		mongo.getCollection("settings").deleteMany(new Document());
		RunRequests.holdTheTurns(mvc, jobMessages);
	}

	@AfterEach
	void letTheTurnsGo() {
		jobMessages.reset();
	}

	@ParameterizedTest(name = "at {0}")
	@ValueSource(strings = { "2030-01-02T02:00:00Z", "2030-01-02T02:59:59.999Z" })
	void readGivesTheWaitingRunOfTheStartWhenTheLatestStartTimeIsLater(Instant now) {
		Map<String, Object> started = start(makeAWorkflow());

		CLOCK.set(now);

		assertThat(read(started)).isEqualTo(started).containsEntry("state", "waiting");
	}

	@ParameterizedTest(name = "at {0}")
	@ValueSource(strings = { "2030-01-02T03:00:00Z", "2030-01-02T03:00:00.001Z", "2030-02-01T00:00:00Z" })
	void readGivesTheFailedRunWithStartTooLateWhenTheLatestStartTimeIsThere(Instant now) {
		Map<String, Object> started = start(makeAWorkflow());

		CLOCK.set(now);

		assertStartedTooLate(read(started), started, "2030-01-02T03:00:00Z");
	}

	@Test
	void readGivesTheCompletedRunWithTheTimesOfItsStartWhenCoreStartsAgainDuringTheWait() throws Exception {
		Map<String, Object> started = start(makeAWorkflow());
		CLOCK.set(Instant.parse("2030-01-02T02:59:59.999Z"));

		try (ConfigurableApplicationContext again = startCoreAgain()) {
			await().atMost(Duration.ofSeconds(10))
				.untilAsserted(() -> assertThat(read(again, started)).as("the read after the restart")
					.containsEntry("state", "completed")
					.containsEntry("startedAt", "2030-01-02T02:59:59.999Z")
					.containsEntry("requestedAt", started.get("requestedAt"))
					.containsEntry("startBefore", "2030-01-02T03:00:00Z"));
		}
	}

	@Test
	void readGivesTheFailedRunWithStartTooLateWhenCoreStartsAgainAtTheLatestStartTime() throws Exception {
		Map<String, Object> started = start(makeAWorkflow());
		CLOCK.set(Instant.parse("2030-01-02T03:00:00Z"));

		try (ConfigurableApplicationContext again = startCoreAgain()) {
			await().during(Duration.ofSeconds(1))
				.atMost(Duration.ofSeconds(5))
				.untilAsserted(() -> assertStartedTooLate(read(again, started), started, "2030-01-02T03:00:00Z"));
		}
	}

	@Test
	void readKeepsTheLatestStartTimeOfTheEarlierRunWhenAnAdminMakesTheWaitShorter() {
		String key = makeAWorkflow();
		Map<String, Object> earlier = start(key);

		SettingsRequests.set(mvc, MAX_WAIT, "1");
		Map<String, Object> later = start(key);

		assertThat(later).as("the later run").containsEntry("startBefore", "2030-01-02T02:01:00Z");
		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
		assertStartedTooLate(read(later), later, "2030-01-02T02:01:00Z");
		assertThat(read(earlier)).as("the earlier run during its wait").isEqualTo(earlier)
			.containsEntry("startBefore", "2030-01-02T03:00:00Z")
			.containsEntry("state", "waiting");
		CLOCK.set(Instant.parse("2030-01-02T03:00:00Z"));
		assertStartedTooLate(read(earlier), earlier, "2030-01-02T03:00:00Z");
	}

	@Test
	void readKeepsTheEarlierRunFailedWhenAnAdminMakesTheWaitLonger() {
		String key = makeAWorkflow();
		Map<String, Object> earlier = start(key);
		CLOCK.set(Instant.parse("2030-01-02T03:00:00Z"));

		SettingsRequests.set(mvc, MAX_WAIT, "10080");
		Map<String, Object> later = start(key);

		assertStartedTooLate(read(earlier), earlier, "2030-01-02T03:00:00Z");
		assertThat(later).as("the later run").containsEntry("startBefore", "2030-01-09T03:00:00Z")
			.containsEntry("state", "waiting");
	}

	/**
	 * The run is failed from its latest start time on, with 1 error for the full run and not for a node. Each field that
	 * does not depend on the state is the same as in the response of the start.
	 */
	private static void assertStartedTooLate(Map<String, Object> run, Map<String, Object> started, String endedAt) {
		assertThat(run).as("the run after its latest start time").containsOnlyKeys(started.keySet())
			.containsEntry("run", started.get("run"))
			.containsEntry("workflow", started.get("workflow"))
			.containsEntry("startedBy", started.get("startedBy"))
			.containsEntry("requestedAt", started.get("requestedAt"))
			.containsEntry("startBefore", started.get("startBefore"))
			.containsEntry("state", "failed")
			.containsEntry("endedAt", endedAt);
		assertThat((List<?>) run.get("errors")).as("the errors").singleElement()
			.satisfies(error -> {
				Map<?, ?> fields = (Map<?, ?>) error;
				assertThat(fields.get("code")).as("the code of the error").isEqualTo("start-too-late");
				assertThat(fields.containsKey("alias")).as("the error has an alias").isFalse();
				assertThat((String) fields.get("message")).as("the message of the error").isNotBlank();
			});
	}

	/** Makes a workflow that sends no request for the default admin, and gives its key. */
	private String makeAWorkflow() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				WorkflowFixture.withoutARequest().toString()));
	}

	/** The fields of the run record of a start, which core must keep. */
	private Map<String, Object> start(String key) {
		MvcTestResult start = RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), key);
		assertThat(start).as("the start of the workflow").hasStatus(HttpStatus.CREATED);
		return WorkflowRequests.fieldsOf(start);
	}

	/** The fields of a read of the run, which core must find. */
	private Map<String, Object> read(Map<String, Object> started) {
		MvcTestResult read = RunRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				(String) started.get("run"));
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	/** Starts core with its web server on the database, the master key and the clock of this test. */
	private static ConfigurableApplicationContext startCoreAgain() {
		return CoreStartup.runWithClock(CLOCK, Map.of(), CoreStartup.dataDirectoryOfAnotherInstance(dataDir),
				CoreStartup.mongoUri(LocalMongo.uriFor(RunWaitIntegrationTest.class)),
				CoreStartup.arg("spring.main.web-application-type", "servlet"), CoreStartup.arg("server.port", "0"));
	}

	/** The fields of a read of the run through the web server of the core instance, which must find the run. */
	private static Map<String, Object> read(ConfigurableApplicationContext instance, Map<String, Object> started)
			throws IOException, InterruptedException {
		HttpResponse<String> login = HTTP.send(HttpRequest.newBuilder(uri(instance, LoginRequests.LOGIN_PATH))
			.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
			.POST(HttpRequest.BodyPublishers.ofString(LoginRequests
				.loginBody(SetupContext.DEFAULT_ADMIN_USERNAME, SetupContext.FIRST_ADMIN_PASSWORD)))
			.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(login.statusCode()).as("the status code of the login").isEqualTo(200);
		String sessionJwt = JsonPath.read(login.body(), "$.sessionJwt");
		HttpResponse<String> read = HTTP.send(
				HttpRequest.newBuilder(uri(instance, RunRequests.PATH + "/" + started.get("run")))
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).GET().build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(read.statusCode()).as("the status code of the read").isEqualTo(200);
		return WorkflowRequests.fieldsOf(read.body());
	}

	private static URI uri(ConfigurableApplicationContext instance, String path) {
		return URI.create("http://localhost:" + instance.getEnvironment().getProperty("local.server.port") + path);
	}

	/** Puts the record of the job messages between core and the transport of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
