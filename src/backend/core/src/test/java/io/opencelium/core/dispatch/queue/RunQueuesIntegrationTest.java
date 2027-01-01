package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.mongodb.client.MongoClient;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

/**
 * The collection {@code run_queues} has 1 document for each tenant with a waiting or an open run, in the database of the
 * installation. So each core instance finds these tenants, also after a restart.
 * <ul>
 * <li>In the self-host mode, the document of the tenant {@code self-host-tenant} is there while a run waits. After the last
 * run, the collection is empty.</li>
 * <li>A start writes the document before the run record, so a crash between the 2 writes loses no run. Core removes a
 * document without a waiting and without an open run. This can come before the run record is there, so a start writes the
 * document again after it.</li>
 * <li>The tenant that waits longest for a turn comes first. Another start does not change its place while a run of it waits,
 * and a turn puts it behind the other tenants.</li>
 * <li>A remove has no effect when the tenant started a run after the read of the document, also when the tenant has a new
 * document then.</li>
 * <li>The limit for the open runs of 1 tenant has no effect in the self-host mode.</li>
 * </ul>
 * The tests of the sequence and of the remove use a database of their own, because the application looks into its run
 * queues at a short interval.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunQueuesIntegrationTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final String RUN_QUEUES = "run_queues";

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private static final String TICKETS = "/tickets";

	/** In this time, core examines its run queues again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunQueuesIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@MockitoSpyBean
	RunQueuesRepository runQueuesOfTheApplication;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	MongoClient client;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	/** {@link LocalMongo} drops only the database of the application. */
	@AfterAll
	static void stopTheExternalSystemAndDropTheOtherDatabase(@Autowired MongoClient client) {
		external.close();
		client.getDatabase(otherDatabase()).drop();
	}

	@BeforeEach
	void resetTheClockTheDataAndTheExternalSystem() {
		CLOCK.set(START);
		mongo.getCollection("settings").deleteMany(new Document());
		client.getDatabase(otherDatabase()).drop();
		external.server().resetAll();
		external.server().stubFor(WireMock.any(anyUrl()).willReturn(noContent()));
	}

	/** So no run of this test uses a place during the next one. */
	@AfterEach
	void letEachRunEnd() {
		StoredRuns.removeEachWithoutATurn(mongo);
		external.release();
		await().atMost(LONGEST_WAIT)
			.untilAsserted(
					() -> assertThat(StoredRuns.countWithoutAnEnd(mongo)).as("the open runs after the test").isZero());
	}

	@Test
	void theCollectionHas1DocumentOfTheSelfHostTenantWhileARunWaitsAndNoneAfterTheLastRun() {
		SettingsRequests.set(mvc, "runs.max-parallel", "1");
		external.holdAnswersTo(TICKETS);
		String open = start(aWorkflowWithARequest());
		awaitTheOpenRequests(1);

		String waiting = start(aWorkflowWithoutARequest());

		assertThat(storedQueues()).as("the documents while a run waits")
			.singleElement()
			.satisfies(queue -> assertThat(queue.values()).as("the values of the document").contains("self-host-tenant"));
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, waiting)).as("the run without a place")
			.containsEntry("state", "waiting");
		external.release();
		assertThat(RunRequests.awaitTheEnd(mvc, open)).as("the first run").containsEntry("state", "completed");
		assertThat(RunRequests.awaitTheEnd(mvc, waiting)).as("the second run").containsEntry("state", "completed");
		awaitNoStoredQueue();
	}

	/**
	 * The database refuses the run record, as after a crash before its write. The start is repeated, because the application
	 * can remove the document between a start and the read of the test.
	 */
	@Test
	void aStartWritesTheDocumentBeforeTheRunRecordAndCoreRemovesItWhenNoRunWaits() {
		String workflow = aWorkflowWithoutARequest();
		RunRequests.awaitTheEnd(mvc, start(workflow));
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			await().atMost(LONGEST_WAIT).untilAsserted(() -> {
				LoginRequests.assertProblem(RunRequests.start(mvc, admin, workflow), HttpStatus.INTERNAL_SERVER_ERROR,
						"start-failed");
				assertThat(storedQueues()).as("the documents after a start without a run record").hasSize(1);
			});
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		awaitNoStoredQueue();
	}

	/**
	 * The queue of another core instance finds no waiting run before the write of the run record, and it removes the
	 * document of the first write. The spy makes this remove, and it counts the waiting runs at the second write. Else
	 * it is the real repository.
	 */
	@Test
	void aStartWritesTheDocumentAgainAfterTheRunRecordWhenAnotherInstanceRemovedItInTheMeantime() {
		SettingsRequests.set(mvc, "runs.max-parallel", "1");
		external.holdAnswersTo(TICKETS);
		String open = start(aWorkflowWithARequest());
		awaitTheOpenRequests(1);
		String workflow = aWorkflowWithoutARequest();
		willAnswer(invocation -> {
			invocation.callRealMethod();
			mongo.getCollection(RUN_QUEUES).deleteMany(new Document());
			return null;
		}).given(runQueuesOfTheApplication).keepFirstStart(any());
		List<Long> waitingRuns = new CopyOnWriteArrayList<>();
		willAnswer(invocation -> {
			waitingRuns.add(StoredRuns.countWithoutATurn(mongo));
			return invocation.callRealMethod();
		}).given(runQueuesOfTheApplication).keepStart(any());

		String waiting = start(workflow);

		assertThat(waitingRuns).as("the waiting run records at the second write of the document").containsExactly(1L);
		assertThat(storedQueues()).as("the documents after the start")
			.singleElement()
			.satisfies(queue -> assertThat(queue.values()).as("the values of the document").contains("self-host-tenant"));
		external.release();
		assertThat(RunRequests.awaitTheEnd(mvc, open)).as("the first run").containsEntry("state", "completed");
		assertThat(RunRequests.awaitTheEnd(mvc, waiting)).as("the run without another start")
			.containsEntry("state", "completed");
	}

	@Test
	void theLimitOfATenantStopsNoRunInTheSelfHostMode() {
		SettingsRequests.set(mvc, "runs.max-parallel-per-tenant", "1");
		external.holdAnswersTo(TICKETS);
		String workflow = aWorkflowWithARequest();

		start(workflow);
		start(workflow);

		awaitTheOpenRequests(2);
	}

	@Test
	void findAllGivesTheTenantThatWaitsLongestForATurnFirst() {
		RunQueuesRepository runQueues = runQueuesOfAnotherDatabase();
		runQueues.keepStart(GLOBEX);
		CLOCK.advance(Duration.ofSeconds(1));
		runQueues.keepStart(ACME);
		CLOCK.advance(Duration.ofSeconds(1));
		runQueues.keepStart(GLOBEX);

		assertThat(runQueues.findAll()).as("the entries after another start of GLOBEX")
			.extracting(RunQueueDocument::tenantId, RunQueueDocument::waitsSince)
			.containsExactly(tuple("globex", Instant.parse("2030-01-02T02:00:00Z")),
					tuple("acme", Instant.parse("2030-01-02T02:00:01Z")));
		CLOCK.advance(Duration.ofSeconds(1));
		runQueues.keepTurn(GLOBEX);

		assertThat(runQueues.findAll()).as("the entries after a turn of GLOBEX")
			.extracting(RunQueueDocument::tenantId, RunQueueDocument::waitsSince)
			.containsExactly(tuple("acme", Instant.parse("2030-01-02T02:00:01Z")),
					tuple("globex", Instant.parse("2030-01-02T02:00:03Z")));
	}

	/** The clock does not move, so the time of the 2 starts is the same. */
	@Test
	void removeKeepsTheDocumentOnlyWhenTheTenantStartedARunAfterTheRead() {
		RunQueuesRepository runQueues = runQueuesOfAnotherDatabase();
		runQueues.keepStart(GLOBEX);
		runQueues.keepStart(ACME);
		RunQueueDocument beforeTheStart = entryOf(ACME, runQueues);
		runQueues.keepStart(ACME);

		assertThat(runQueues.remove(beforeTheStart)).as("the remove after another start").isFalse();
		assertThat(tenantsOf(runQueues)).as("the tenants after this remove").containsExactlyInAnyOrder("acme", "globex");

		RunQueueDocument beforeTheTurn = entryOf(ACME, runQueues);
		CLOCK.advance(Duration.ofSeconds(1));
		runQueues.keepTurn(ACME);

		assertThat(runQueues.remove(beforeTheTurn)).as("the remove after a turn").isTrue();
		assertThat(tenantsOf(runQueues)).as("the tenants after the second remove").containsExactly("globex");
	}

	/** 2 core instances read the same document. The second one removes it after a new start of the tenant. */
	@Test
	void removeKeepsANewDocumentOfTheTenantWhenAnotherInstanceRemovedTheOneOfTheRead() {
		RunQueuesRepository runQueues = runQueuesOfAnotherDatabase();
		runQueues.keepStart(ACME);
		RunQueueDocument read = entryOf(ACME, runQueues);
		assertThat(runQueues.remove(read)).as("the remove of the other instance").isTrue();
		runQueues.keepStart(ACME);

		assertThat(runQueues.remove(read)).as("the later remove").isFalse();

		assertThat(tenantsOf(runQueues)).as("the tenants after the later remove").containsExactly("acme");
	}

	private static RunQueueDocument entryOf(TenantId tenant, RunQueuesRepository runQueues) {
		return runQueues.findAll()
			.stream()
			.filter(entry -> entry.tenantId().equals(tenant.value()))
			.findFirst()
			.orElseThrow();
	}

	private static List<String> tenantsOf(RunQueuesRepository runQueues) {
		return runQueues.findAll().stream().map(RunQueueDocument::tenantId).toList();
	}

	private RunQueuesRepository runQueuesOfAnotherDatabase() {
		return new RunQueuesRepository(new MongoTemplate(client, otherDatabase()), CLOCK);
	}

	private static String otherDatabase() {
		return LocalMongo.databaseFor(RunQueuesIntegrationTest.class) + "_other";
	}

	private List<Document> storedQueues() {
		return mongo.getCollection(RUN_QUEUES).find().into(new ArrayList<>());
	}

	private void awaitNoStoredQueue() {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(storedQueues()).as("the documents when no run waits").isEmpty());
	}

	private static void awaitTheOpenRequests(int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(number, anyRequestedFor(urlPathEqualTo(TICKETS))));
	}

	/** The default admin of the setup starts the workflow. Gives the run ID. */
	private String start(String workflow) {
		return RunRequests.runOf(RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

	/** The workflow has 1 raw request, and the external system holds its answer when the test says it. */
	private String aWorkflowWithARequest() {
		return make(WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), TICKETS)).put("name", "Sync " + UUID.randomUUID()).toString());
	}

	/** A run of this workflow is completed directly after its start. */
	private String aWorkflowWithoutARequest() {
		return make(WorkflowFixture.withoutARequest().put("name", "Wait " + UUID.randomUUID()).toString());
	}

	/** Makes the workflow of the default admin, which core must keep, and gives its key. */
	private String make(String workflow) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow));
	}

}
