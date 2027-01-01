package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Phaser;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.mongodb.client.MongoClient;
import com.mongodb.client.model.UpdateOptions;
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
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.monitoring.WaitingRun;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.CloudTenant;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * In the cloud mode, the setting {@code runs.max-parallel-per-tenant} gives the most open runs of 1 tenant.
 * <ul>
 * <li>With the default 5, the sixth run of a tenant waits until 1 of its open runs ends. A run of another tenant starts in
 * the meantime.</li>
 * <li>The database refuses the turn above the limit. So 2 turns at the same moment, for example of 2 core instances, cannot
 * use the last place of a tenant together. With another free place, the 2 of them start.</li>
 * <li>A change of the setting applies without a restart. A higher limit starts the next waiting runs. A lower one stops no
 * open run and removes no waiting run, and the next run starts only when fewer runs are open than the new limit permits.</li>
 * <li>When all places of core are in use, the next place goes to the tenant that waits longest for a turn. The wait of a
 * tenant begins with a start while no other run of it waits, and it begins again with each turn.</li>
 * <li>A run in its turn uses 1 place of its tenant, also before the database shows the turn. So no younger run gets the last
 * place before it.</li>
 * <li>A run whose process is lost counts until the end of its longest downtime, which is 24 hours.</li>
 * <li>A run that waits for its own workflow counts for no limit, and it stops no other run of its tenant. The choices
 * {@code wait} and {@code skip} of a tenant have no effect on another tenant.</li>
 * <li>With a broker host in the settings, core cannot execute a run, so a run fails at once, also at the limit.</li>
 * </ul>
 * Each tenant has a database of its own. The settings of the installation are in the system database, and the test writes them
 * there, because no tenant of the cloud mode can change them. A run has an open request until the test permits its answer.
 * Each start comes 1 second after the one before it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TenantLimitCloudTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration ONE_SECOND = Duration.ofSeconds(1);

	/** In this time, core examines its run queues again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** Longer than the time between 2 looks of core into its run queues. */
	private static final Duration TIME_OF_THE_NEXT_LOOK = Duration.ofSeconds(5);

	/** In this time, core would give a turn that it must not give, after a start or after the end of a run. */
	private static final Duration TIME_OF_A_WRONG_TURN = Duration.ofSeconds(1);

	private static final Duration LONGEST_DOWNTIME = Duration.ofHours(24);

	/** The pairs of turns at the same moment. */
	private static final int PAIRS = 12;

	private static final String MAX_PARALLEL = "max-parallel";

	private static final String MAX_PARALLEL_PER_TENANT = "max-parallel-per-tenant";

	private static final String TICKETS = "/tickets";

	private static final String ORDERS = "/orders";

	private static final String REPORTS = "/reports";

	/** In the system database, with 1 document for each tenant. */
	private static final String LIST_OF_THE_TENANTS = "run_queues";

	private static FakeExternalSystem external;

	/** Gives the tenants of each test an ID of their own. */
	private static int tests;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, TenantLimitCloudTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@TestBean
	MongoConnectionResolver mongoConnectionResolver;

	static MongoConnectionResolver mongoConnectionResolver() {
		return CloudTenant.databasesFor(TenantLimitCloudTest.class);
	}

	@Autowired
	MockMvcTester mvc;

	/** Of the system database. */
	@Autowired
	MongoTemplate mongo;

	@Autowired
	MongoClient client;

	@Autowired
	RecordedJobMessages jobMessages;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	RunTurn runTurn;

	@Autowired
	SecondStartRule rule;

	private CloudTenant acme;

	private CloudTenant globex;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystemAndDropTheDatabasesOfTheTenants() {
		external.close();
		CloudTenant.dropTheDatabases(TenantLimitCloudTest.class);
	}

	@BeforeEach
	void resetTheClockTheSettingsAndTheFakesAndMakeTheTenants(@Autowired ApplicationContext application) {
		CLOCK.set(START);
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
		tests++;
		acme = CloudTenant.withAMember(application, "acme-" + tests);
		globex = CloudTenant.withAMember(application, "globex-" + tests);
	}

	/** So no run of this test uses a place during the next one. */
	@AfterEach
	void letEachRunEnd() {
		Stream.of(acme, globex).map(this::databaseOf).forEach(StoredRuns::removeEachWithoutATurn);
		external.release();
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(Stream.of(acme, globex).map(this::databaseOf))
				.as("the open runs of the tenants after the test")
				.allSatisfy(ofTheTenant -> assertThat(StoredRuns.countWithoutAnEnd(ofTheTenant)).isZero()));
	}

	/** The run to the orders ends first, so it frees exactly 1 place of the tenant. */
	@Test
	void theSixthRunOfATenantWaitsUntilAnotherOneEndsAndARunOfAnotherTenantStarts() {
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(ORDERS);
		String tickets = make(acme, aRequestTo(TICKETS));
		String first = start(acme, make(acme, aRequestTo(ORDERS)));
		List<String> runs = new ArrayList<>(Stream.generate(() -> start(acme, tickets)).limit(4).toList());
		awaitTheRequestsTo(ORDERS, 1);
		awaitTheRequestsTo(TICKETS, 4);

		String sixth = start(acme, tickets);
		String ofGlobex = start(globex, make(globex, aRequestTo(REPORTS)));

		assertCompletes(globex, ofGlobex);
		assertWaits(acme, sixth);
		external.releaseAnswersTo(ORDERS);
		assertCompletes(acme, first);
		awaitTheRequestsTo(TICKETS, 5);
		external.release();
		runs.add(sixth);
		assertThat(runs).allSatisfy(run -> assertCompletes(acme, run));
		runs.add(first);
		runs.add(ofGlobex);
		assertThat(jobMessages.runs()).as("the runs with a turn").containsExactlyInAnyOrderElementsOf(runs);
	}

	/**
	 * GLOBEX uses the only place of core, so the queue gives no turn, and the test gives the turns itself. ACME can have 1 open
	 * run. The 2 turns of a pair start together. With only a count of the open runs before the write, the 2 turns of a pair can
	 * both find a free place, so there are many pairs.
	 */
	@Test
	void giveLeavesOneOf2RunsWaitingWhenBothGetTheirTurnAtTheSameMomentAtTheLimitOfTheirTenant() {
		set(MAX_PARALLEL, 1);
		setTheLimit(1);
		external.holdAnswersTo(ORDERS);
		String ofGlobex = start(globex, make(globex, aRequestTo(ORDERS)));
		awaitTheRequestsTo(ORDERS, 1);
		String workflow = make(acme, aRequestTo(TICKETS));
		for (int pair = 0; pair < PAIRS; pair++) {
			external.holdAnswersTo(TICKETS);
			List<WaitingRun> runs = List.of(new WaitingRun(start(acme, workflow), workflow),
					new WaitingRun(start(acme, workflow), workflow));
			Map<String, Document> before = storedRunsOf(acme, runs);

			Map<WaitingRun, TurnResult> results = giveAtTheSameMoment(acme, runs);

			assertThat(results.values()).as("the results of the 2 turns")
				.containsOnlyOnce(TurnResult.GIVEN_TO_THE_ENGINE);
			WaitingRun open = runs.stream().filter(run -> results.get(run) == TurnResult.GIVEN_TO_THE_ENGINE).findFirst()
				.orElseThrow();
			WaitingRun refused = runs.getFirst().equals(open) ? runs.getLast() : runs.getFirst();
			assertStaysWithoutATurn(refused, before);
			assertThat(giveTheTurn(acme, refused)).as("the result of a later turn during the open run")
				.isNotEqualTo(TurnResult.GIVEN_TO_THE_ENGINE);
			assertStaysWithoutATurn(refused, before);
			StoredRuns.remove(databaseOf(acme), refused.run());
			external.releaseAnswersTo(TICKETS);
			assertCompletes(acme, open.run());
		}
		assertThat(read(globex, ofGlobex)).as("the run in the only place").containsEntry("state", "running");
	}

	/** As above, but ACME can have 2 open runs. The 2 turns first try the same place, and 1 of them needs the other place. */
	@Test
	void giveOpensBoth2RunsWhenBothGetTheirTurnAtTheSameMomentAndTheirTenantHas2FreePlaces() {
		set(MAX_PARALLEL, 1);
		setTheLimit(2);
		external.holdAnswersTo(ORDERS);
		start(globex, make(globex, aRequestTo(ORDERS)));
		awaitTheRequestsTo(ORDERS, 1);
		String workflow = make(acme, aRequestTo(TICKETS));
		for (int pair = 0; pair < PAIRS; pair++) {
			external.holdAnswersTo(TICKETS);
			List<WaitingRun> runs = List.of(new WaitingRun(start(acme, workflow), workflow),
					new WaitingRun(start(acme, workflow), workflow));

			Map<WaitingRun, TurnResult> results = giveAtTheSameMoment(acme, runs);

			assertThat(results.values()).as("the results of the 2 turns").containsOnly(TurnResult.GIVEN_TO_THE_ENGINE);
			external.releaseAnswersTo(TICKETS);
			assertThat(runs).allSatisfy(run -> assertCompletes(acme, run.run()));
		}
	}

	@Test
	void theNextRunStartsWithoutARestartWhenTheLimitOfTheTenantsIsHigher() {
		setTheLimit(1);
		external.holdAnswersTo(TICKETS);
		String workflow = make(acme, aRequestTo(TICKETS));
		start(acme, workflow);
		String second = start(acme, workflow);
		String third = start(acme, workflow);
		awaitTheRequestsTo(TICKETS, 1);
		assertWaits(acme, second, third);

		setTheLimit(2);

		awaitTheRequestsTo(TICKETS, 2);
		assertWaits(acme, third);
		assertThat(read(acme, second)).as("the oldest waiting run").containsEntry("state", "running");
	}

	/** The new limit is 1, so the waiting run needs the end of all 3 open runs. */
	@Test
	void theOpenRunsGoOnAndTheWaitingRunWaitsForTheirEndsWhenTheLimitOfTheTenantsIsLower() {
		setTheLimit(3);
		List<String> paths = List.of("/first", "/second", "/third");
		paths.forEach(external::holdAnswersTo);
		List<String> open = paths.stream().map(path -> start(acme, make(acme, aRequestTo(path)))).toList();
		paths.forEach(path -> awaitTheRequestsTo(path, 1));
		String waiting = start(acme, make(acme, aRequestTo(TICKETS)));

		setTheLimit(1);

		await().during(TIME_OF_THE_NEXT_LOOK)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> {
				assertThat(open).allSatisfy(run -> assertThat(read(acme, run)).as("an open run")
					.containsEntry("state", "running"));
				assertThat(read(acme, waiting)).as("the waiting run").containsEntry("state", "waiting");
			});
		for (int number = 0; number < 2; number++) {
			external.releaseAnswersTo(paths.get(number));
			assertCompletes(acme, open.get(number));
			assertWaits(acme, waiting);
		}
		external.releaseAnswersTo(paths.getLast());
		assertCompletes(acme, open.getLast());
		assertCompletes(acme, waiting);
	}

	/**
	 * Core has 1 place. ACME waits first, and it is behind GLOBEX after each of its turns. The clock moves before each end of
	 * a run, so each turn has its own time.
	 */
	@Test
	void theTenantThatWaitsLongestForATurnGetsTheNextPlaceWhenNoPlaceIsFree() {
		set(MAX_PARALLEL, 1);
		List<String> paths = List.of("/1", "/2", "/3", "/4", "/5");
		paths.forEach(external::holdAnswersTo);
		String first = start(acme, make(acme, aRequestTo("/1")));
		awaitTheRequestsTo("/1", 1);
		String second = start(acme, make(acme, aRequestTo("/2")));
		String fourth = start(acme, make(acme, aRequestTo("/4")));
		String third = start(globex, make(globex, aRequestTo("/3")));
		String fifth = start(globex, make(globex, aRequestTo("/5")));
		List<String> turns = List.of(first, second, third, fourth, fifth);

		for (int turn = 1; turn < turns.size(); turn++) {
			CLOCK.advance(ONE_SECOND);
			external.releaseAnswersTo(paths.get(turn - 1));
			List<String> untilNow = turns.subList(0, turn + 1);
			await().atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(jobMessages.runs()).as("the runs in the sequence of their turns")
					.containsExactlyElementsOf(untilNow));
		}
	}

	/**
	 * Core has 1 place, and the first run of ACME uses it. No other run of ACME waits when GLOBEX starts its run. So GLOBEX
	 * waits longer than ACME, although ACME had a turn before that.
	 */
	@Test
	void theWaitOfATenantBeginsAgainWhenItStartsARunAndNoOtherRunOfItWaits() {
		set(MAX_PARALLEL, 1);
		external.holdAnswersTo(TICKETS);
		String first = start(acme, make(acme, aRequestTo(TICKETS)));
		awaitTheRequestsTo(TICKETS, 1);
		String ofGlobex = start(globex, make(globex, aRequestTo(REPORTS)));
		String second = start(acme, make(acme, aRequestTo(ORDERS)));

		external.release();

		assertCompletes(acme, second);
		assertThat(jobMessages.runs()).as("the runs in the sequence of their turns")
			.containsExactly(first, ofGlobex, second);
	}

	/**
	 * GLOBEX uses the only place of core, so the queue gives no turn, and the test asks for the next run itself. The older run
	 * is in its turn. Without its place, the younger run could take the last place of ACME before it.
	 */
	@Test
	void findNextCountsARunInItsTurnAsOneOpenRunBeforeAndAfterTheWriteOfItsTurn() {
		set(MAX_PARALLEL, 1);
		external.holdAnswersTo(ORDERS);
		start(globex, make(globex, aRequestTo(ORDERS)));
		awaitTheRequestsTo(ORDERS, 1);
		external.holdAnswersTo(TICKETS);
		String workflow = make(acme, aRequestTo(TICKETS));
		WaitingRun older = new WaitingRun(start(acme, workflow), workflow);
		WaitingRun younger = new WaitingRun(start(acme, workflow), workflow);

		setTheLimit(1);
		assertThat(findNextDuringTheTurnOf(older)).as("the next run with the limit 1").isEmpty();
		setTheLimit(2);
		assertThat(findNextDuringTheTurnOf(older)).as("the next run with the limit 2").contains(younger);
		assertThat(giveTheTurn(acme, older)).as("the turn").isEqualTo(TurnResult.GIVEN_TO_THE_ENGINE);
		assertThat(findNextDuringTheTurnOf(older)).as("the next run after the write of the turn").contains(younger);
	}

	/**
	 * A process that starts again finds the tenants of its open runs in this list. The run of GLOBEX shows that core removes
	 * the document of a tenant without an open run.
	 */
	@Test
	void theListOfTheTenantsKeepsTheTenantUntilTheEndOfItsOpenRunWhenNoRunWaits() {
		external.holdAnswersTo(TICKETS);
		String open = start(acme, make(acme, aRequestTo(TICKETS)));
		awaitTheRequestsTo(TICKETS, 1);
		assertCompletes(globex, start(globex, make(globex, aRequestTo(REPORTS))));

		await().during(TIME_OF_THE_NEXT_LOOK)
			.atMost(LONGEST_WAIT.plus(TIME_OF_THE_NEXT_LOOK))
			.untilAsserted(() -> assertThat(listedTenants()).as("the tenants during the open run")
				.contains(acme.id().value())
				.doesNotContain(globex.id().value()));
		external.release();
		assertCompletes(acme, open);

		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(listedTenants()).as("the tenants after the open run")
				.doesNotContain(acme.id().value()));
	}

	/** The next run starts 10 minutes before the end of the downtime, because a session JWT is valid for 15 minutes. */
	@Test
	void theNextRunStartsWhenTheLongestDowntimeOfTheProcessOfTheOpenRunEnds(@Autowired ApplicationContext application) {
		setTheLimit(1);
		external.holdAnswersTo(TICKETS);
		String started = start(acme, make(acme, aRequestTo(TICKETS)));
		await().atMost(LONGEST_WAIT).untilAsserted(() -> {
			Map<String, Object> open = read(acme, started);
			assertThat(open).as("the open run").containsEntry("state", "running");
			assertThat(RunAssertions.nodesOf(open).get("request_1")).as("the node with the open request")
				.containsEntry("state", "running");
		});
		String lost = StoredRuns.loseTheProcessOf(databaseOf(acme), started);
		Instant lastSign = StoredRuns.signOfLifeOf(databaseOf(acme), lost);
		external.release();
		CLOCK.set(lastSign.plus(LONGEST_DOWNTIME).minus(Duration.ofMinutes(10)));
		acme = acme.withANewSessionJwt(application);
		String next = start(acme, make(acme, aRequestTo(ORDERS)));
		assertWaits(acme, next);

		CLOCK.set(lastSign.plus(LONGEST_DOWNTIME).minusMillis(1));
		await().during(TIME_OF_THE_NEXT_LOOK)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(read(acme, next)).as("the next run before the 24 hours")
				.containsEntry("state", "waiting"));
		CLOCK.set(lastSign.plus(LONGEST_DOWNTIME).plusSeconds(1));

		assertCompletes(acme, next);
		RunAssertions.assertDowntimeTooLong(read(acme, lost), "request_1");
	}

	/**
	 * ACME can have 2 open runs. The second run of its workflow with {@code wait} waits for the first one, and uses no place of
	 * the tenant. So a run of another workflow starts, and only the next one waits because of the limit.
	 */
	@Test
	void aRunThatWaitsForItsWorkflowUsesNoPlaceOfItsTenantAndHoldsNoOtherRun() {
		setTheLimit(2);
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(ORDERS);
		String oneAtATime = make(acme, withTheChoice("wait", aRequestTo(TICKETS)));
		String open = start(acme, oneAtATime);
		awaitTheRequestsTo(TICKETS, 1);
		String behindTheOpenRun = start(acme, oneAtATime);
		String orders = make(acme, aRequestTo(ORDERS));
		String other = start(acme, orders);
		awaitTheRequestsTo(ORDERS, 1);
		String atTheLimit = start(acme, orders);

		String ofGlobex = make(globex, withTheChoice("wait", aRequestTo(REPORTS)));
		assertCompletes(globex, start(globex, ofGlobex));
		assertCompletes(globex, start(globex, ofGlobex));

		assertWaits(acme, behindTheOpenRun, atTheLimit);
		external.releaseAnswersTo(ORDERS);
		assertCompletes(acme, other);
		assertCompletes(acme, atTheLimit);
		assertWaits(acme, behindTheOpenRun);
		external.releaseAnswersTo(TICKETS);
		assertCompletes(acme, open);
		assertCompletes(acme, behindTheOpenRun);
	}

	/** With {@code skip}, the run at the limit is the only one of its workflow, so core skips another start. */
	@Test
	void aRunWithSkipWaitsAtTheLimitOfItsOwnTenantAndSkipsOnlyTheStartsOfItsWorkflow() {
		setTheLimit(1);
		external.holdAnswersTo(TICKETS);
		start(acme, make(acme, aRequestTo(TICKETS)));
		awaitTheRequestsTo(TICKETS, 1);
		String onlyOnce = make(acme, withTheChoice("skip", aRequestTo(ORDERS)));

		String waiting = start(acme, onlyOnce);

		assertWaits(acme, waiting);
		RunAssertions.assertSkipped(RunRequests.start(mvc, acme.sessionJwt(), onlyOnce));
		assertCompletes(globex, start(globex, make(globex, withTheChoice("skip", aRequestTo(REPORTS)))));
		assertThat(read(acme, waiting)).as("the run at the limit").containsEntry("state", "waiting");
		external.release();
		assertCompletes(acme, waiting);
		assertCompletes(acme, start(acme, onlyOnce));
	}

	@Test
	void aRunAtTheLimitFailsAtOnceWhenTheSettingsGetABrokerHost() {
		setTheLimit(1);
		external.holdAnswersTo(TICKETS);
		String open = start(acme, make(acme, aRequestTo(TICKETS)));
		awaitTheRequestsTo(TICKETS, 1);
		String waiting = start(acme, make(acme, aRequestTo(ORDERS)));
		assertWaits(acme, waiting);

		setInTheSystemDatabase("broker.host", "rabbit.internal");

		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(read(acme, waiting)).as("the run at the limit").containsEntry("state", "failed"));
		assertThat(RunAssertions.singleErrorOf(read(acme, waiting))).as("the error")
			.containsEntry("code", "transport-not-available");
		assertThat(read(acme, open)).as("the open run").containsEntry("state", "running");
	}

	private void setTheLimit(int openRuns) {
		set(MAX_PARALLEL_PER_TENANT, openRuns);
	}

	/** A setting of the runs. */
	private void set(String name, int value) {
		setInTheSystemDatabase("runs." + name, value);
	}

	private void setInTheSystemDatabase(String settingKey, Object value) {
		mongo.getCollection("settings")
			.updateOne(new Document("_id", "installation"), new Document("$set", new Document(settingKey, value)),
					new UpdateOptions().upsert(true));
	}

	private List<String> listedTenants() {
		return mongo.getCollection(LIST_OF_THE_TENANTS)
			.find()
			.into(new ArrayList<>())
			.stream()
			.map(entry -> entry.getString("_id"))
			.toList();
	}

	private MongoTemplate databaseOf(CloudTenant tenant) {
		return tenant.mongo(client, TenantLimitCloudTest.class);
	}

	/** The member of the tenant starts the workflow, 1 second after the start before. Gives the run ID. */
	private String start(CloudTenant tenant, String workflow) {
		CLOCK.advance(ONE_SECOND);
		return RunRequests.runOf(RunRequests.start(mvc, tenant.sessionJwt(), workflow));
	}

	private Map<String, Object> read(CloudTenant tenant, String run) {
		MvcTestResult read = RunRequests.read(mvc, tenant.sessionJwt(), run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	private void assertCompletes(CloudTenant tenant, String run) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(read(tenant, run)).as("the run of %s", tenant.id())
				.containsEntry("state", "completed"));
	}

	private void assertWaits(CloudTenant tenant, String... runs) {
		await().during(TIME_OF_A_WRONG_TURN)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(runs).allSatisfy(run -> assertThat(read(tenant, run))
				.as("the waiting run of %s", tenant.id())
				.containsEntry("state", "waiting")));
		assertThat(jobMessages.runs()).as("the runs with a turn").doesNotContain(runs);
	}

	/** Gives each run its turn on a thread of its own, all at the same moment. */
	private Map<WaitingRun, TurnResult> giveAtTheSameMoment(CloudTenant tenant, List<WaitingRun> runs) {
		Phaser sameMoment = new Phaser(runs.size());
		Map<WaitingRun, CompletableFuture<TurnResult>> turns = new LinkedHashMap<>();
		runs.forEach(run -> turns.put(run, CompletableFuture.supplyAsync(() -> {
			sameMoment.arriveAndAwaitAdvance();
			return giveTheTurn(tenant, run);
		}, Thread::startVirtualThread)));
		Map<WaitingRun, TurnResult> results = new LinkedHashMap<>();
		turns.forEach((run, result) -> {
			assertThat(result).as("the turn").succeedsWithin(LONGEST_WAIT);
			results.put(run, result.join());
		});
		return results;
	}

	private TurnResult giveTheTurn(CloudTenant tenant, WaitingRun run) {
		return TenantTasks.call(tenantRunner, tenant.id(), () -> runTurn.give(run));
	}

	/** The search of the queue for the next run of ACME, while this process gives a run of ACME its turn. */
	private Optional<WaitingRun> findNextDuringTheTurnOf(WaitingRun run) {
		return TenantTasks.call(tenantRunner, acme.id(), () -> rule.findNext(Set.of(run)));
	}

	private Map<String, Document> storedRunsOf(CloudTenant tenant, List<WaitingRun> runs) {
		return runs.stream().collect(Collectors.toMap(WaitingRun::run, run -> StoredRuns.find(databaseOf(tenant), run.run())));
	}

	/** @param before the stored runs of ACME before the turn */
	private void assertStaysWithoutATurn(WaitingRun refused, Map<String, Document> before) {
		assertThat(StoredRuns.find(databaseOf(acme), refused.run())).as("the stored run after its refused turn")
			.isEqualTo(before.get(refused.run()))
			.containsEntry("state", "waiting")
			.doesNotContainKey("turnAt");
		assertThat(jobMessages.numberOf(refused.run())).as("the job messages of the refused run").isZero();
	}

	private static void awaitTheRequestsTo(String path, int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(number, anyRequestedFor(urlPathEqualTo(path))));
	}

	/** Makes the workflow of the member of the tenant, which core must keep, and gives its key. */
	private String make(CloudTenant tenant, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, tenant.sessionJwt(), workflow.toString()));
	}

	/** The workflow has 1 raw request, and the external system holds its answer when the test says it. */
	private static ObjectNode aRequestTo(String path) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), path)).put("name", "Sync " + UUID.randomUUID());
	}

	private static ObjectNode withTheChoice(String secondStart, ObjectNode workflow) {
		workflow.putObject("settings").put("secondStart", secondStart);
		return workflow;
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
