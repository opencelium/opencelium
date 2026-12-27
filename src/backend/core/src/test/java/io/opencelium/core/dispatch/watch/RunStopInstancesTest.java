package io.opencelium.core.dispatch.watch;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.opencelium.core.testsupport.assertion.HttpAssertions.assertStatusCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * An installation has 2 core instances on 1 database, and no broker. The first one executes the runs, and an OpenCelium user
 * reads and stops them through the second one.
 * <ul>
 * <li>A read through the second instance gives the state of each node.</li>
 * <li>The engine of the first instance gets the stop 5 seconds later at the latest. Then the open request comes to its end,
 * the external system gets no later request, and the run shows {@code stopped} with the username.</li>
 * <li>A stop that comes while the run waits is not lost, also when the engine gets the job message of the run only after
 * it. The run shows {@code stopped} with the username then too. The stop gets to the engine before the first request or
 * during it, and the external system gets no later request in both cases.</li>
 * </ul>
 * The second instance is the real application with a web server on a random port, with the data directory and the clock of
 * the first one. 2 runs of another workflow have its turns, so only the first instance gives a turn. The workflow has the 3
 * {@code request} nodes {@code getTickets_1}, {@code createCI_1} and {@code notify_1} in sequence. The owner starts the run
 * at 02:00:00, and the stop comes at 02:00:03.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunStopInstancesTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final String STOP = "2030-01-02T02:00:03Z";

	private static final String LATER = "2030-01-02T02:00:05Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	private static final Duration LONGEST_WAY_OF_A_STOP = Duration.ofSeconds(5);

	private static final Duration LONGEST_DELAY_OF_A_CHANGE = Duration.ofSeconds(2);

	/** The external system and the 2 instances are in the same process, so a request comes in some milliseconds. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	/** Longer than the way of a stop, and it ends, so that a failed test does not hold a start for all time. */
	private static final Duration LONGEST_HOLD_OF_A_JOB_MESSAGE = Duration.ofSeconds(20);

	private static final Map<String, Object> NOT_STARTED = Map.of("state", "not-started");

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String MESSAGES = "/messages";

	/** The job messages of the second instance, which its transport holds. */
	private static final RecordedJobMessages HELD_JOB_MESSAGES = new RecordedJobMessages();

	private static FakeExternalSystem external;

	private static ConfigurableApplicationContext secondInstance;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunStopInstancesTest.class, () -> dataDir);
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
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The job messages and the stops that the engine of the first instance gets. */
	@Autowired
	RecordedJobMessages jobMessages;

	private LoggedInUser owner;

	/** The run that the test started. */
	private String started;

	/** The first instance makes the keys of the installation at its start, so it is a parameter here. */
	@BeforeAll
	static void startTheExternalSystemAndTheSecondInstance(@Autowired ApplicationContext firstInstance) {
		external = new FakeExternalSystem();
		secondInstance = CoreStartup.runAsAnInstance(CLOCK, dataDir, LocalMongo.uriFor(RunStopInstancesTest.class),
				HELD_JOB_MESSAGES);
		RunRequests.holdTheTurns(CoreStartup.mvcOf(secondInstance), HELD_JOB_MESSAGES);
	}

	@AfterAll
	static void stopTheSecondInstanceAndTheExternalSystem() {
		HELD_JOB_MESSAGES.letGo();
		if (secondInstance != null) {
			secondInstance.close();
		}
		external.close();
	}

	@BeforeEach
	void resetTheClockAndTheFakes() {
		CLOCK.set(Instant.parse(START));
		jobMessages.reset();
		external.server().resetAll();
		external.server().stubFor(get(urlPathEqualTo(TICKETS)).willReturn(okJson("""
				{ "id": 4711, "title": "Printer" }""")));
		external.server().stubFor(post(urlPathEqualTo(OBJECTS)).willReturn(okJson("""
				{ "id": 9001 }""").withStatus(201)));
		external.server().stubFor(post(urlPathEqualTo(MESSAGES)).willReturn(aResponse().withStatus(204)));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** So the run sends no request during the next test. */
	@AfterEach
	void endTheRun() {
		external.release();
		if (started != null) {
			RunRequests.awaitTheEnd(mvc, started);
		}
	}

	@Test
	void readThroughTheSecondInstanceGivesTheOpenNodeWhenTheFirstInstanceExecutesTheRun() {
		external.holdAnswersTo(TICKETS);
		String run = start(aSequence());
		awaitTheFirstRequest();

		await().atMost(LONGEST_DELAY_OF_A_CHANGE)
			.untilAsserted(() -> assertThat(throughTheSecondInstance("GET", "/api/runs/" + run, 200))
				.as("the run record of the second instance")
				.containsEntry("state", "running")
				.containsEntry("nodes", Map.of("getTickets_1", Map.of("state", "running", "startedAt", START),
						"createCI_1", NOT_STARTED, "notify_1", NOT_STARTED)));
	}

	/** The external system answers the first request at 02:00:05, and the run ends then without a second request. */
	@Test
	void stopThroughTheSecondInstanceLetsTheOpenRequestEndAndSendsNoLaterRequestWhenARequestIsOpen() throws Exception {
		external.holdAnswersTo(TICKETS);
		String run = start(aSequence());
		awaitTheFirstRequest();

		Map<String, Object> stop = stopThroughTheSecondInstance(run);

		assertThat(stop).as("the run record of the stop")
			.containsEntry("run", run)
			.containsEntry("endedAt", null)
			.containsEntry("stop", theStopOfTheOwner());
		awaitTheStopInTheFirstInstance(run);
		CLOCK.set(Instant.parse(LATER));
		external.release();
		assertThat(assertStoppedByTheOwner(run)).as("the run record").containsEntry("endedAt", LATER);
		external.server().verify(1, anyRequestedFor(urlPathEqualTo(TICKETS)));
	}

	/**
	 * The first instance gives the run its turn, and then the job message needs time on its way to the engine. The stop comes
	 * in this time, so the engine does not know the run when it gets the stop for the first time.
	 * <p>
	 * After the job message, the stop and the first request come in no fixed order. The run sends nothing when the engine gets
	 * the stop again before the first request. In the other order, the first request is open when the stop comes. So the test
	 * asserts only the results that both orders have.
	 */
	@Test
	void stopThroughTheSecondInstanceStopsTheRunWhenTheEngineGetsTheJobMessageAfterTheStop() throws Exception {
		external.holdAnswersTo(TICKETS);
		CountDownLatch way = new CountDownLatch(1);
		jobMessages.changeEach(jobMessage -> {
			awaitTheEndOfTheWay(way);
			return jobMessage;
		});
		String workflow = aSequence();
		CompletableFuture<Void> start = CompletableFuture.runAsync(() -> start(workflow));
		String run;
		try {
			run = awaitTheRunRecordOf(workflow);
			awaitTheJobMessageOnItsWay(run);

			assertThat(stopThroughTheSecondInstance(run)).as("the run record of the stop")
				.containsEntry("state", "waiting")
				.containsEntry("stop", theStopOfTheOwner());
			awaitTheStopInTheFirstInstance(run);
		}
		finally {
			way.countDown();
			start.join();
		}

		releaseTheAnswerAfterTheWayOfTheStop(run);
		assertStoppedByTheOwner(run);
	}

	/**
	 * Sends the held answer after the longest way of a stop. It sends the answer earlier when the run ended, or when the engine
	 * gets 2 stops during this wait. The first of them possibly began before the engine had the run, but the second one comes
	 * after it and has an effect. The engine possibly has the stop already and gets no other one, so the end of the wait is no
	 * failure.
	 */
	private void releaseTheAnswerAfterTheWayOfTheStop(String run) {
		long earlierStops = stopsInTheFirstInstance(run);
		long begin = System.nanoTime();
		await().atMost(LONGEST_WAY_OF_A_STOP.plus(LONGEST_WAIT))
			.until(() -> stopsInTheFirstInstance(run) > earlierStops + 1
					|| RunRequests.readAsTheDefaultAdmin(mvc, run).get("endedAt") != null
					|| System.nanoTime() - begin >= LONGEST_WAY_OF_A_STOP.toNanos());
		external.release();
	}

	/** The run ends without a request of its second or its third node. Gives the run record. */
	private Map<String, Object> assertStoppedByTheOwner(String run) {
		Map<String, Object> ended = RunRequests.awaitTheEnd(mvc, run);
		assertThat(ended).as("the run record").containsEntry("state", "stopped")
			.containsEntry("stop", theStopOfTheOwner())
			.containsEntry("errors", List.of());
		external.server().verify(0, anyRequestedFor(urlPathEqualTo(OBJECTS)));
		external.server().verify(0, anyRequestedFor(urlPathEqualTo(MESSAGES)));
		return ended;
	}

	private Map<String, Object> theStopOfTheOwner() {
		return Map.of("username", LoginRequests.usernameOf(mongo, owner), "requestedAt", STOP);
	}

	/** The owner stops the run at 02:00:03 through the second instance. Gives the run record of the response. */
	private Map<String, Object> stopThroughTheSecondInstance(String run) throws Exception {
		CLOCK.set(Instant.parse(STOP));
		return throughTheSecondInstance("POST", "/api/runs/" + run + "/stop", 202);
	}

	/** Sends the request of the owner to the second instance, and gives the run record of the response. */
	private Map<String, Object> throughTheSecondInstance(String method, String path, int statusCode) throws Exception {
		int port = secondInstance.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
		HttpResponse<String> response = HttpCalls.responseOf(new HttpCalls(port).send(owner, method, path));
		assertStatusCode("request to the second instance", response, statusCode);
		return WorkflowRequests.fieldsOf(response.body());
	}

	private void awaitTheStopInTheFirstInstance(String run) {
		await().atMost(LONGEST_WAY_OF_A_STOP)
			.untilAsserted(() -> assertThat(stopsInTheFirstInstance(run))
				.as("the stops of the run that the engine of the first instance got")
				.isPositive());
	}

	private long stopsInTheFirstInstance(String run) {
		return jobMessages.stops().stream().filter(run::equals).count();
	}

	private static void awaitTheFirstRequest() {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(1, anyRequestedFor(urlPathEqualTo(TICKETS))));
	}

	/** Gives the run ID of the only run of the workflow, before the response of its start. */
	private String awaitTheRunRecordOf(String workflow) {
		return await().atMost(LONGEST_WAIT)
			.until(() -> mongo.getCollection(StoredRuns.COLLECTION).find(new Document("workflowKey", workflow)).first(),
					stored -> stored != null)
			.getString("_id");
	}

	private void awaitTheJobMessageOnItsWay(String run) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.numberOf(run)).as("the job messages of the run").isEqualTo(1L));
	}

	private static void awaitTheEndOfTheWay(CountDownLatch way) {
		try {
			assertThat(way.await(LONGEST_HOLD_OF_A_JOB_MESSAGE.toSeconds(), TimeUnit.SECONDS))
				.as("the release of the job message")
				.isTrue();
		}
		catch (InterruptedException interrupted) {
			throw new IllegalStateException("The held job message was interrupted.", interrupted);
		}
	}

	/** Makes the workflow of the owner with a workflow name of its own, and gives its key. */
	private String aSequence() {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withASequence()
					.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
	}

	/** The owner starts the workflow through the first instance. Gives the run ID. */
	private String start(String workflow) {
		started = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
		return started;
	}

	/** Puts the record of the job messages and of the stops between core and the transport of the first instance. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
