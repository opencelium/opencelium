package io.opencelium.core.trigger.request;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import tools.jackson.databind.node.ObjectNode;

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
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The choice {@code skip} in the settings of a workflow: a start gives a run only when no other run of the workflow waits
 * for its turn or is open. A run is open from its turn to its end state.
 * <ul>
 * <li>Each other start gets the status code 409 and {@code run-skipped}. Core keeps no run record of it, and the first run
 * goes on to its usual end. Another workflow still starts.</li>
 * <li>Each end of the first run permits the next start: a completed run, a failed run, also at its turn, a stop, and the
 * latest start time of a run without a turn.</li>
 * <li>The last saved version of the workflow has the choice that applies. After a change to {@code skip}, a run of the time
 * before the change counts too. After a change to {@code parallel}, a start gives a run during the open one.</li>
 * <li>Core examines the access of the sender first, then this choice, and then the space of the run queue. So a sender who
 * cannot start the workflow does not learn that it has an open run.</li>
 * </ul>
 * The external system holds the answer to the first request of a run while the test needs the run open. For a run that
 * waits, core has only 1 place, and a run of another workflow uses it. The clock of the application stands at 02:00:00 and
 * moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SecondStartSkipIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	private static final String MAX_WAIT = "runs.max-wait-minutes";

	/** For the turn and the first request of a run, and for the end of the open runs. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** Each round has 2 starts at the same time. */
	private static final int ROUNDS = 10;

	private static final String TICKETS = "/tickets";

	private static final String OBJECTS = "/objects";

	private static final String REPORTS = "/reports";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SecondStartSkipIntegrationTest.class, () -> dataDir);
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

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void resetTheClockTheDataAndTheExternalSystem() {
		CLOCK.set(Instant.parse(START));
		StoredRuns.removeEach(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** So no run of this test uses a place during the next one. */
	@AfterEach
	void letEachRunEnd() {
		StoredRuns.removeEachWithoutATurn(mongo);
		external.release();
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredRuns.countWithoutAnEnd(mongo)).as("the open runs after the test")
				.isZero());
	}

	/** The other workflow has the choice {@code skip} too, and it has no run. So it still starts during the open run. */
	@Test
	void startGivesRunSkippedAndKeepsNoRunWhenARunOfTheWorkflowIsOpen() {
		String workflow = make(aWorkflowWith("skip"));
		String another = make(aRequestToTheReports());
		String open = startARunWithAnOpenRequest(workflow);

		assertGivesRunSkipped(workflow);

		assertCompletes(start(another));
		external.release();
		assertCompletes(open);
		assertCompletes(start(workflow));
	}

	/** The first run waits for the only place, so its own workflow must not stop its turn. */
	@Test
	void startGivesRunSkippedAndTheWaitingRunStillGetsItsTurnWhenARunOfTheWorkflowWaits() {
		useTheOnlyPlace();
		String workflow = make(aWorkflowWith("skip"));
		String waiting = start(workflow);

		assertGivesRunSkipped(workflow);

		assertWaitsWithoutATurn(waiting);
		external.release();
		assertCompletes(waiting);
		assertCompletes(start(workflow));
	}

	/** In each round, the 2 starts come at the same moment, and the run of the round before ended. */
	@Test
	void startGives1RunAnd1TimeRunSkippedWhen2StartsComeAtTheSameTime() {
		String workflow = make(aWorkflowWith("skip"));

		for (int round = 0; round < ROUNDS; round++) {
			long before = StoredRuns.count(mongo);
			external.holdAnswersTo(TICKETS);

			List<MvcTestResult> starts = RunRequests.startAtTheSameMoment(List.of(mvc, mvc), owner.sessionJwt(), workflow);

			String run = RunAssertions.runOfTheOnlyStart(starts);
			assertThat(StoredRuns.count(mongo)).as("the stored run records after the 2 starts").isEqualTo(before + 1);
			external.release();
			assertCompletes(run);
		}
	}

	/**
	 * 1 waiting run is the limit of the tenant and of each workflow. The other workflow has the choice {@code skip} too, and
	 * it has no run, so only the full run queue refuses its start. This start leaves nothing that refuses a later one.
	 */
	@Test
	void startGivesRunSkippedAndNotTooManyWaitingWhenARunOfTheWorkflowWaitsInAFullRunQueue() {
		useTheOnlyPlace();
		SettingsRequests.set(mvc, "runs.max-waiting", "1");
		SettingsRequests.set(mvc, "runs.max-waiting-per-workflow", "1");
		String workflow = make(aWorkflowWith("skip"));
		String another = make(aWorkflowWith("skip"));
		String waiting = start(workflow);

		assertGivesRunSkipped(workflow);

		LoginRequests.assertProblem(RunRequests.start(mvc, owner.sessionJwt(), another), HttpStatus.TOO_MANY_REQUESTS,
				"too-many-waiting");
		external.release();
		assertCompletes(waiting);
		assertCompletes(start(another));
	}

	@Test
	void startGivesARunWhenTheOpenRunOfTheWorkflowFailed() {
		external.server().stubFor(any(urlPathEqualTo(TICKETS)).willReturn(aResponse().withStatus(404)));
		String workflow = make(aWorkflowWith("skip"));
		String failing = startARunWithAnOpenRequest(workflow);
		assertGivesRunSkipped(workflow);
		external.server().stubFor(any(urlPathEqualTo(TICKETS)).willReturn(noContent()));

		external.release();

		assertFailsWith(failing, "status-code");
		assertCompletes(start(workflow));
	}

	/** With a locked owner of the workflow, each run fails at its turn. Another OpenCelium user can still start it. */
	@Test
	void startGivesARunWhenTheLastRunOfTheWorkflowFailedAtItsTurn() {
		String workflow = make(aWorkflowWith("skip"));
		LoggedInUser sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		share(workflow, sender, "execute");
		lockTheOwner();

		String first = RunRequests.runOf(RunRequests.start(mvc, sender.sessionJwt(), workflow));
		assertFailsWith(first, "owner-locked");
		String second = RunRequests.runOf(RunRequests.start(mvc, sender.sessionJwt(), workflow));

		assertFailsWith(second, "owner-locked");
	}

	/** The stop interrupts no open request, so the run is open until its answer. */
	@Test
	void startGivesRunSkippedUntilTheEndOfTheOpenRunWhenAnOpenCeliumUserStoppedIt() {
		String workflow = make(aWorkflowWith("skip"));
		String stopped = startARunWithAnOpenRequest(workflow);
		stop(stopped);

		assertGivesRunSkipped(workflow);

		external.release();
		assertThat(RunRequests.awaitTheEnd(mvc, stopped)).as("the stopped run").containsEntry("state", "stopped");
		assertCompletes(start(workflow));
	}

	@Test
	void startGivesARunWhenAnOpenCeliumUserStoppedTheRunThatWaited() {
		useTheOnlyPlace();
		String workflow = make(aWorkflowWith("skip"));
		String stopped = start(workflow);
		assertGivesRunSkipped(workflow);

		stop(stopped);
		String next = start(workflow);

		external.release();
		assertCompletes(next);
		assertThat(read(stopped)).as("the stopped run").containsEntry("state", "stopped").containsEntry("startedAt", null);
	}

	/** The latest start time of the first run is 02:01:00. The only place is in use, so core gives no turn at this time. */
	@Test
	void startGivesARunWhenTheRunThatWaitedCameToItsLatestStartTime() {
		useTheOnlyPlace();
		String workflow = make(aWorkflowWith("skip"));
		SettingsRequests.set(mvc, MAX_WAIT, "1");
		String late = start(workflow);
		SettingsRequests.set(mvc, MAX_WAIT, "null");
		CLOCK.set(Instant.parse("2030-01-02T02:00:59.999Z"));
		assertGivesRunSkipped(workflow);

		CLOCK.set(Instant.parse("2030-01-02T02:01:00Z"));
		String next = start(workflow);

		external.release();
		assertCompletes(next);
		assertFailsWith(late, "start-too-late");
	}

	/** At the start and at the turn of the open run, the workflow had another choice. */
	@ParameterizedTest(name = "from {0}")
	@ValueSource(strings = { "parallel", "wait" })
	void startGivesRunSkippedWhenTheWorkflowChangedToSkipDuringAnOpenRun(String earlierChoice) {
		String workflow = make(aWorkflowWith(earlierChoice));
		String open = startARunWithAnOpenRequest(workflow);
		changeTheChoice(workflow, "skip");

		assertGivesRunSkipped(workflow);

		external.release();
		assertCompletes(open);
		assertCompletes(start(workflow));
	}

	/** At the start of the waiting run, the workflow had another choice. */
	@ParameterizedTest(name = "from {0}")
	@ValueSource(strings = { "parallel", "wait" })
	void startGivesRunSkippedWhenTheWorkflowChangedToSkipDuringTheWaitOfARun(String earlierChoice) {
		useTheOnlyPlace();
		String workflow = make(aWorkflowWith(earlierChoice));
		String waiting = start(workflow);
		changeTheChoice(workflow, "skip");

		assertGivesRunSkipped(workflow);

		assertWaitsWithoutATurn(waiting);
		external.release();
		assertCompletes(waiting);
		assertCompletes(start(workflow));
	}

	@Test
	void startGivesARunDuringTheOpenRunWhenTheWorkflowChangedFromSkipToParallel() {
		String workflow = make(aWorkflowWith("skip"));
		String open = startARunWithAnOpenRequest(workflow);
		assertGivesRunSkipped(workflow);

		changeTheChoice(workflow, "parallel");
		String next = start(workflow);

		awaitTheRequests(TICKETS, 2);
		external.release();
		assertCompletes(open);
		assertCompletes(next);
	}

	/**
	 * The clocks of 2 core instances are not equal. So the run with the choice {@code wait} can have an earlier time than the
	 * run that started before it with {@code skip}, and then it is the oldest one in the run queue. The 2 runs must not hold
	 * each other, and they must not hold the run of the other workflow.
	 */
	@Test
	void eachWaitingRunGetsItsTurnWhenALaterRunOfTheWorkflowHasAnEarlierTimeThanTheRunWithSkip() {
		useTheOnlyPlace();
		String workflow = make(aWorkflowWith("skip"));
		CLOCK.set(Instant.parse("2030-01-02T02:00:02Z"));
		String withSkip = start(workflow);
		assertGivesRunSkipped(workflow);
		changeTheChoice(workflow, "wait");
		CLOCK.set(Instant.parse("2030-01-02T02:00:01Z"));
		String withAnEarlierTime = start(workflow);
		CLOCK.set(Instant.parse("2030-01-02T02:00:03Z"));
		String ofAnotherWorkflow = start(make(aWorkflowWith("parallel")));

		external.release();

		assertThat(List.of(withSkip, withAnEarlierTime, ofAnotherWorkflow)).allSatisfy(this::assertCompletes);
	}

	/** The first response comes before the first run of the workflow, so a difference would show the open run. */
	@ParameterizedTest(name = "{0}: {1}, {2}")
	@CsvSource({ "view, FORBIDDEN, access-denied", "none, NOT_FOUND, workflow-not-found" })
	void startGivesTheSameErrorOfTheAccessAsWithoutAnOpenRunWhenTheSenderCannotStartTheWorkflow(String level,
			HttpStatus status, String code) {
		String workflow = make(aWorkflowWith("skip"));
		LoggedInUser sender = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		if (!level.equals("none")) {
			share(workflow, sender, level);
		}
		MvcTestResult withoutAnOpenRun = RunRequests.start(mvc, sender.sessionJwt(), workflow);
		startARunWithAnOpenRequest(workflow);
		assertGivesRunSkipped(workflow);

		MvcTestResult duringTheOpenRun = RunRequests.start(mvc, sender.sessionJwt(), workflow);

		LoginRequests.assertProblem(duringTheOpenRun, status, code);
		assertThat(LoginRequests.bodyOf(duringTheOpenRun)).as("the body during the open run")
			.isEqualTo(LoginRequests.bodyOf(withoutAnOpenRun));
	}

	/** The owner starts the workflow. Core skips the start and keeps no run record of it. */
	private void assertGivesRunSkipped(String workflow) {
		long before = StoredRuns.count(mongo);

		MvcTestResult start = RunRequests.start(mvc, owner.sessionJwt(), workflow);

		RunAssertions.assertSkipped(start);
		assertThat(StoredRuns.count(mongo)).as("the stored run records after the skipped start").isEqualTo(before);
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run").containsEntry("state", "completed");
	}

	private void assertFailsWith(String run, String code) {
		Map<String, Object> failed = RunRequests.awaitTheEnd(mvc, run);
		assertThat(failed).as("the run with the error %s", code).containsEntry("state", "failed");
		assertThat(RunAssertions.singleErrorOf(failed)).as("the error of the run").containsEntry("code", code);
	}

	/** Core reads the version of the workflow at the turn, so a run without a turn has no revision number. */
	private void assertWaitsWithoutATurn(String run) {
		Map<String, Object> waiting = read(run);
		assertThat(waiting).as("the run without a place").containsEntry("state", "waiting");
		assertThat(((Map<?, ?>) waiting.get("workflow")).get("revision")).as("the revision number").isNull();
	}

	/** Core has 1 place, and the open run of another workflow uses it until the external system answers. */
	private void useTheOnlyPlace() {
		SettingsRequests.set(mvc, "runs.max-parallel", "1");
		external.holdAnswersTo(REPORTS);
		start(make(aRequestToTheReports()));
		awaitTheRequests(REPORTS, 1);
	}

	/** The external system holds its answer to the first request of the run. */
	private String startARunWithAnOpenRequest(String workflow) {
		external.holdAnswersTo(TICKETS);
		String run = start(workflow);
		awaitTheRequests(TICKETS, 1);
		return run;
	}

	private static void awaitTheRequests(String path, int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(number, anyRequestedFor(urlPathEqualTo(path))));
	}

	/** The owner starts the workflow, which must give a run. Gives the run ID. */
	private String start(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), workflow));
	}

	private void stop(String run) {
		assertThat(RunRequests.stop(mvc, owner.sessionJwt(), run)).as("the stop").hasStatus(HttpStatus.ACCEPTED);
	}

	private Map<String, Object> read(String run) {
		return RunRequests.readAsTheDefaultAdmin(mvc, run);
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	/** The first change of the workflow, which must have a choice already. */
	private void changeTheChoice(String workflow, String secondStart) {
		assertThat(WorkflowRequests.patch(mvc, owner.sessionJwt(), workflow, "\"1\"", """
				[ { "op": "replace", "path": "/settings/secondStart", "value": "%s" } ]
				""".formatted(secondStart))).as("the change of the workflow").hasStatusOk();
	}

	private void lockTheOwner() {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), owner.userId(),
				"{\"locked\": true}")).as("the lock of the owner").hasStatusOk();
	}

	private void share(String workflow, LoggedInUser user, String level) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	/** A workflow with a request to the tickets and then one to the objects, and with a choice for the second start. */
	private static ObjectNode aWorkflowWith(String secondStart) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", aRequestTo(TICKETS));
		nodes.put("createCI_1", aRequestTo(OBJECTS));
		return withTheChoice(WorkflowFixture.withNodes(nodes), secondStart);
	}

	/** A workflow with 1 request to the reports and with the choice {@code skip}. */
	private static ObjectNode aRequestToTheReports() {
		return withTheChoice(WorkflowFixture.withNode("sendReport_1", aRequestTo(REPORTS)), "skip");
	}

	private static String aRequestTo(String path) {
		return """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), path);
	}

	private static ObjectNode withTheChoice(ObjectNode workflow, String secondStart) {
		workflow.putObject("settings").put("secondStart", secondStart);
		return workflow;
	}

}
