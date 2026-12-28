package io.opencelium.core.trigger.request;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The run queue has space for a limited number of waiting runs. The setting {@code runs.max-waiting} gives the number for
 * the tenant, 1000 by default, and {@code runs.max-waiting-per-workflow} the number for 1 workflow, 500 by default.
 * <ul>
 * <li>A start into a full run queue gets the status code 429 and {@code too-many-waiting}. The text names the setting and
 * its limit. Core keeps no run record of this start.</li>
 * <li>When the runs of 1 workflow are at their limit, another workflow still starts. When the runs of the tenant are at
 * their limit, no workflow starts, whoever is its owner.</li>
 * <li>Only a run that waits for its turn counts. An open run, a run that ended, a stopped run, a run that waits after its
 * latest start time and a run of another tenant do not count.</li>
 * <li>A change of a setting applies to the next start. A lower limit stops no open run and removes no waiting run.</li>
 * <li>Core examines the access of the sender first. So the response to a sender without a sufficient access level does not
 * show that the run queue is full.</li>
 * </ul>
 * Core has 1 place, and a run of the workflow of the test uses it: the external system holds the answer to its request.
 * So each later run waits, until the test releases the answer. For the default limits, the test puts copies of a waiting
 * run into the database. This core instance did not start them, so it finds them as it finds the runs of another instance.
 * The clock of the application stands at 02:00:00 and moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WaitingRunLimitsIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	private static final String MAX_WAITING = "runs.max-waiting";

	private static final String MAX_WAITING_PER_WORKFLOW = "runs.max-waiting-per-workflow";

	private static final String MAX_WAIT = "runs.max-wait-minutes";

	/** For the turn and the first request of a run, and for the end of the open runs. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WaitingRunLimitsIntegrationTest.class, () -> dataDir);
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

	private LoggedInUser owner;

	/** The workflow key of the workflow whose first run uses the only place. */
	private String workflow;

	/** The run ID of the run in the only place. */
	private String open;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void useTheOnlyPlace() {
		CLOCK.set(Instant.parse(START));
		StoredRuns.removeEach(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
		external.holdAnswers();
		SettingsRequests.set(mvc, "runs.max-parallel", "1");
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		workflow = makeAWorkflowOf(owner);
		open = start(workflow);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(1, anyRequestedFor(anyUrl())));
	}

	/** So no run of this test uses the place during the next one. */
	@AfterEach
	void letEachRunEnd() {
		mongo.getCollection(StoredRuns.COLLECTION)
			.deleteMany(new Document("state", "waiting").append("turnAt", null));
		external.release();
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(numberOfTheOpenRuns()).as("the open runs after the test").isZero());
	}

	@Test
	void startGivesTooManyWaitingAndKeepsNoRunWhen500RunsOfTheWorkflowWait() {
		String another = makeAWorkflowOf(owner);
		StoredRuns.keepCopies(mongo, start(workflow), 498);
		assertGivesARun(owner, workflow);

		assertGivesTooManyWaiting(owner, workflow, MAX_WAITING_PER_WORKFLOW, 500);

		assertGivesARun(owner, another);
	}

	/** 500 runs of the first workflow and 499 of the second one wait, so the run of the third one is the last that can wait. */
	@Test
	void startGivesTooManyWaitingForEachWorkflowWhen1000RunsOfTheTenantWait() {
		String second = makeAWorkflowOf(owner);
		String third = makeAWorkflowOf(owner);
		LoggedInUser anotherOwner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String withoutARun = makeAWorkflowOf(anotherOwner);
		StoredRuns.keepCopies(mongo, start(workflow), 499);
		StoredRuns.keepCopies(mongo, start(second), 498);
		assertGivesARun(owner, third);

		assertGivesTooManyWaiting(owner, second, MAX_WAITING, 1000);
		assertGivesTooManyWaiting(owner, third, MAX_WAITING, 1000);
		assertGivesTooManyWaiting(anotherOwner, withoutARun, MAX_WAITING, 1000);
		LoginRequests.assertProblem(RunRequests.start(mvc, owner.sessionJwt(), workflow), HttpStatus.TOO_MANY_REQUESTS,
				"too-many-waiting");
	}

	/** The open run is a run of the same workflow, and it does not count. */
	@Test
	void startGivesTooManyWaitingForThisWorkflowOnlyWhenItHasTheMostPermittedWaitingRuns() {
		SettingsRequests.set(mvc, MAX_WAITING_PER_WORKFLOW, "2");
		String another = makeAWorkflowOf(owner);
		assertGivesARun(owner, workflow);
		assertGivesARun(owner, workflow);

		assertGivesTooManyWaiting(owner, workflow, MAX_WAITING_PER_WORKFLOW, 2);

		assertGivesARun(owner, another);
		assertGivesARun(owner, another);
		assertGivesTooManyWaiting(owner, another, MAX_WAITING_PER_WORKFLOW, 2);
	}

	@Test
	void startGivesTooManyWaitingForEachWorkflowWhenTheTenantHasTheMostPermittedWaitingRuns() {
		SettingsRequests.set(mvc, MAX_WAITING, "2");
		String another = makeAWorkflowOf(owner);
		assertGivesARun(owner, workflow);
		assertGivesARun(owner, another);

		assertGivesTooManyWaiting(owner, workflow, MAX_WAITING, 2);
		assertGivesTooManyWaiting(owner, another, MAX_WAITING, 2);
		assertGivesTooManyWaiting(owner, makeAWorkflowOf(owner), MAX_WAITING, 2);
	}

	/** The limit of the tenant stops each workflow, so the text must not send the sender to another workflow. */
	@Test
	void startNamesTheLimitOfTheTenantWhenTheRunsOfTheTenantAndOfTheWorkflowAreAtTheirLimits() {
		SettingsRequests.set(mvc, MAX_WAITING, "1");
		SettingsRequests.set(mvc, MAX_WAITING_PER_WORKFLOW, "1");
		assertGivesARun(owner, workflow);

		assertGivesTooManyWaiting(owner, workflow, MAX_WAITING, 1);
	}

	/** Core writes the state {@code running} of the open run a short time after its request, so the test waits for it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { MAX_WAITING, MAX_WAITING_PER_WORKFLOW })
	void startAppliesTheNewLimitAndKeepsTheOpenAndTheWaitingRunsWhenAnAdminChangedTheSetting(String setting) {
		SettingsRequests.set(mvc, setting, "2");
		String first = start(workflow);
		String second = start(workflow);
		assertGivesTooManyWaiting(owner, workflow, setting, 2);

		SettingsRequests.set(mvc, setting, "3");
		String third = start(workflow);
		assertGivesTooManyWaiting(owner, workflow, setting, 3);

		SettingsRequests.set(mvc, setting, "1");
		assertGivesTooManyWaiting(owner, workflow, setting, 1);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, open))
				.as("the open run after the lower limit")
				.containsEntry("state", "running"));
		assertThat(List.of(first, second, third)).as("the waiting runs after the lower limit")
			.allSatisfy(run -> assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).containsEntry("state", "waiting"));

		external.release();
		assertThat(List.of(open, first, second, third)).as("the runs after the answers of the external system")
			.allSatisfy(run -> assertThat(RunRequests.awaitTheEnd(mvc, run)).containsEntry("state", "completed"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { MAX_WAITING, MAX_WAITING_PER_WORKFLOW })
	void startGivesARunWhenTheRunThatWaitedGotItsTurnAndEnded(String setting) {
		SettingsRequests.set(mvc, setting, "1");
		String run = start(workflow);
		assertGivesTooManyWaiting(owner, workflow, setting, 1);

		external.release();
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run that waited").containsEntry("state", "completed");

		assertGivesARun(owner, workflow);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { MAX_WAITING, MAX_WAITING_PER_WORKFLOW })
	void startGivesARunWhenAnOpenCeliumUserStoppedTheRunThatWaited(String setting) {
		SettingsRequests.set(mvc, setting, "1");
		String run = start(workflow);
		assertGivesTooManyWaiting(owner, workflow, setting, 1);

		assertThat(RunRequests.stop(mvc, owner.sessionJwt(), run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);

		assertGivesARun(owner, workflow);
	}

	/** The latest start time of the waiting run is 02:01:00. The database keeps its state {@code waiting} also later. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { MAX_WAITING, MAX_WAITING_PER_WORKFLOW })
	void startGivesARunWhenTheOtherRunStillWaitsAfterItsLatestStartTime(String setting) {
		SettingsRequests.set(mvc, setting, "1");
		SettingsRequests.set(mvc, MAX_WAIT, "1");
		String late = start(workflow);

		CLOCK.set(Instant.parse("2030-01-02T02:00:59.999Z"));
		assertGivesTooManyWaiting(owner, workflow, setting, 1);
		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));

		assertGivesARun(owner, workflow);
		assertThat(StoredRuns.find(mongo, late)).as("the stored run after its latest start time")
			.containsEntry("state", "waiting");
	}

	/** The test moves the waiting run to another tenant, because the self-host mode has only 1 tenant. */
	@Test
	void startGivesARunWhenTheOtherWaitingRunBelongsToAnotherTenant() {
		SettingsRequests.set(mvc, MAX_WAITING, "1");
		String run = start(workflow);
		assertGivesTooManyWaiting(owner, workflow, MAX_WAITING, 1);

		StoredRuns.moveToAnotherTenant(mongo, run);

		assertGivesARun(owner, workflow);
	}

	@ParameterizedTest(name = "{0}: {2}, {3}")
	@CsvSource({ "view, FORBIDDEN, access-denied, " + MAX_WAITING,
			"view, FORBIDDEN, access-denied, " + MAX_WAITING_PER_WORKFLOW,
			"none, NOT_FOUND, workflow-not-found, " + MAX_WAITING,
			"none, NOT_FOUND, workflow-not-found, " + MAX_WAITING_PER_WORKFLOW })
	void startGivesTheErrorOfTheAccessWhenTheSenderCannotStartTheWorkflowAndTheRunQueueIsFull(String level,
			HttpStatus status, String code, String setting) {
		LoggedInUser sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		if (!level.equals("none")) {
			share(workflow, sender, level);
		}
		SettingsRequests.set(mvc, setting, "1");
		start(workflow);
		assertGivesTooManyWaiting(owner, workflow, setting, 1);

		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(start, status, code);
	}

	private void assertGivesARun(LoggedInUser sender, String key) {
		long before = StoredRuns.count(mongo);

		RunRequests.runOf(RunRequests.start(mvc, sender.sessionJwt(), key));

		assertThat(StoredRuns.count(mongo)).as("the stored run records after the start").isEqualTo(before + 1);
	}

	/** The text names only the setting whose limit the start reached, so an admin knows which one to change. */
	private void assertGivesTooManyWaiting(LoggedInUser sender, String key, String setting, int limit) {
		String other = setting.equals(MAX_WAITING) ? MAX_WAITING_PER_WORKFLOW : MAX_WAITING;
		long before = StoredRuns.count(mongo);

		MvcTestResult start = RunRequests.start(mvc, sender.sessionJwt(), key);

		LoginRequests.assertProblem(start, HttpStatus.TOO_MANY_REQUESTS, "too-many-waiting");
		assertThat(start).bodyJson().extractingPath("$.detail").asString().as("the text of the error")
			.containsPattern(theFullKey(setting))
			.doesNotContainPattern(theFullKey(other))
			.containsPattern("(?<!\\d)" + limit + "(?!\\d)");
		assertThat(StoredRuns.count(mongo)).as("the stored run records after the refused start").isEqualTo(before);
	}

	/** One setting key is the first part of the other one, so the text must not go on after the setting key. */
	private static String theFullKey(String setting) {
		return Pattern.quote(setting) + "(?![\\w-])";
	}

	/** The owner starts the workflow, which must give a run. Gives the run ID. */
	private String start(String key) {
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), key));
	}

	/** Makes a workflow with 1 request to the external system and with a workflow name of its own, and gives its key. */
	private String makeAWorkflowOf(LoggedInUser user) {
		String body = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "%s/tickets" }
				""".formatted(external.url())).put("name", "Sync " + UUID.randomUUID()).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, user.sessionJwt(), body));
	}

	private void share(String key, LoggedInUser user, String level) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), key, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private long numberOfTheOpenRuns() {
		return mongo.getCollection(StoredRuns.COLLECTION)
			.countDocuments(new Document("state", new Document("$in", List.of("waiting", "running"))));
	}

}
