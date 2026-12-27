package io.opencelium.core.dispatch.queue;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.CloudTenant;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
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
import static org.junit.jupiter.api.Assertions.assertAll;

/**
 * The limit for the open runs of a tenant with more than 1 core instance in the cloud mode, and after a restart.
 * <ul>
 * <li>2 instances together open 5 runs of a tenant with the default limit, also when the starts or the ends of its runs come
 * at the same moment. A run of another tenant starts in the meantime. Each run starts 1 time.</li>
 * <li>After a restart, core starts the waiting runs of a tenant in the same sequence, without another start of this
 * tenant.</li>
 * </ul>
 * Each test starts its core instances on a new system database. Each tenant has a database of its own. The clock of all
 * instances moves only when a test moves it.
 */
class TenantLimitInstancesTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	/** In this time, each instance examines the run queues again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** Longer than the time between 2 looks of an instance into the run queues. */
	private static final Duration TIME_OF_THE_NEXT_LOOK = Duration.ofSeconds(5);

	/** In real time, for the end of an application context whose open runs end. */
	private static final Duration LONGEST_CLOSE = Duration.ofSeconds(25);

	private static final String TICKETS = "/tickets";

	private static final String ORDERS = "/orders";

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	/** Each instance that the test started, also after its end. */
	private final List<Instance> instances = new ArrayList<>();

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
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
	}

	/** The next test starts with a new system database, so it has the default of each setting. */
	@AfterEach
	void endTheInstancesAndDropTheirDatabases() {
		external.release();
		try {
			assertAll("the end of the instances",
					instances.stream().map(instance -> () -> instance.application().close()));
		}
		finally {
			CloudTenant.dropTheDatabases(TenantLimitInstancesTest.class);
			LocalMongo.drop(TenantLimitInstancesTest.class);
		}
	}

	/**
	 * The 6 runs to the tickets start at the same moment, 3 through each instance. After them, the 6 runs to the orders wait
	 * too. Then the 5 open runs end at the same moment, so the 2 instances try to use the free places together.
	 */
	@Test
	void twoInstancesTogetherOpenOnly5RunsOfATenantAndStartARunOfAnotherTenant() {
		Instance first = startAnInstance();
		Instance second = startAnInstance();
		CloudTenant acme = CloudTenant.withAMember(first.application(), "acme");
		CloudTenant globex = CloudTenant.withAMember(first.application(), "globex");
		external.holdAnswersTo(TICKETS);
		external.holdAnswersTo(ORDERS);
		String tickets = make(first, acme, aRequestTo(TICKETS));
		String orders = make(first, acme, aRequestTo(ORDERS));

		List<String> runs = new ArrayList<>(start3TimesThroughEach(first, second, acme, tickets));
		CLOCK.advance(Duration.ofSeconds(1));
		runs.addAll(start3TimesThroughEach(first, second, acme, orders));

		assertStaysAt5OpenRequestsTo(TICKETS);
		external.server().verify(0, anyRequestedFor(urlPathEqualTo(ORDERS)));
		String ofGlobex = start(second, globex, make(second, globex, WorkflowFixture.withoutARequest()));
		assertCompletes(second, globex, ofGlobex);
		external.releaseAnswersTo(TICKETS);
		assertStaysAt5OpenRequestsTo(ORDERS);
		external.release();
		assertThat(runs).allSatisfy(run -> assertCompletes(first, acme, run));
		runs.add(ofGlobex);
		assertThat(instances.stream().flatMap(instance -> instance.jobMessages().runs().stream()))
			.as("the runs of the 2 instances")
			.containsExactlyInAnyOrderElementsOf(runs);
	}

	/**
	 * The first instance has 1 place, and the run in this place ends during the planned stop. So the place is free then, and 2
	 * runs wait.
	 */
	@Test
	void theWaitingRunsOfATenantStartInTheSameSequenceAfterARestartWithoutAnotherStart() {
		Instance before = startAnInstance();
		CloudTenant acme = CloudTenant.withAMember(before.application(), "acme");
		setThePlaces(before, 1);
		external.holdAnswersTo(TICKETS);
		String open = start(before, acme, make(before, acme, aRequestTo(TICKETS)));
		awaitTheRequestsTo(TICKETS, 1);
		String workflow = make(before, acme, WorkflowFixture.withoutARequest());
		CLOCK.advance(Duration.ofSeconds(1));
		String older = start(before, acme, workflow);
		CLOCK.advance(Duration.ofSeconds(1));
		String younger = start(before, acme, workflow);
		RunQueue queue = before.application().getBean(RunQueue.class);

		CompletableFuture<Void> close = CompletableFuture.runAsync(before.application()::close);
		await().atMost(LONGEST_WAIT).until(() -> !queue.isRunning());
		external.release();
		assertThat(close).as("the end of the first instance").succeedsWithin(LONGEST_CLOSE);
		assertThat(before.jobMessages().runs()).as("the runs of the first instance").containsExactly(open);
		Instance after = startAnInstance();

		assertCompletes(after, acme, older);
		assertCompletes(after, acme, younger);
		assertThat(after.jobMessages().runs()).as("the runs of the next instance in the sequence of their turns")
			.containsExactly(older, younger);
	}

	/** Starts core in the cloud mode on the databases, the data directory and the clock of this test class. */
	private Instance startAnInstance() {
		RecordedJobMessages jobMessages = new RecordedJobMessages();
		ConfigurableApplicationContext application = CoreStartup.runAsACloudInstance(CLOCK, dataDir,
				LocalMongo.uriFor(TenantLimitInstancesTest.class),
				CloudTenant.databasesFor(TenantLimitInstancesTest.class), jobMessages);
		Instance instance = new Instance(application, CoreStartup.mvcOf(application), jobMessages);
		instances.add(instance);
		return instance;
	}

	/** No tenant of the cloud mode can change a setting of the installation, so the test writes it into the system database. */
	private static void setThePlaces(Instance instance, int number) {
		instance.application()
			.getBean(MongoTemplate.class)
			.getCollection("settings")
			.updateOne(new Document("_id", "installation"),
					new Document("$set", new Document("runs.max-parallel", number)), new UpdateOptions().upsert(true));
	}

	private static List<String> start3TimesThroughEach(Instance first, Instance second, CloudTenant tenant,
			String workflow) {
		List<MockMvcTester> instances = List.of(first.mvc(), second.mvc(), first.mvc(), second.mvc(), first.mvc(),
				second.mvc());
		return RunRequests.startAtTheSameMoment(instances, tenant.sessionJwt(), workflow)
			.stream()
			.map(RunRequests::runOf)
			.toList();
	}

	/** The member of the tenant starts the workflow through the instance. Gives the run ID. */
	private static String start(Instance instance, CloudTenant tenant, String workflow) {
		return RunRequests.runOf(RunRequests.start(instance.mvc(), tenant.sessionJwt(), workflow));
	}

	private static void assertCompletes(Instance instance, CloudTenant tenant, String run) {
		await().atMost(LONGEST_WAIT).untilAsserted(() -> {
			MvcTestResult read = RunRequests.read(instance.mvc(), tenant.sessionJwt(), run);
			assertThat(read).as("the read of the run").hasStatusOk();
			Map<String, Object> fields = WorkflowRequests.fieldsOf(read);
			assertThat(fields).as("the run of %s", tenant.id()).containsEntry("state", "completed");
		});
	}

	/** Each of the 2 instances looks into the run queues again in this time. */
	private static void assertStaysAt5OpenRequestsTo(String path) {
		awaitTheRequestsTo(path, 5);
		await().during(TIME_OF_THE_NEXT_LOOK)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(5, anyRequestedFor(urlPathEqualTo(path))));
	}

	private static void awaitTheRequestsTo(String path, int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> external.server().verify(number, anyRequestedFor(urlPathEqualTo(path))));
	}

	/** Makes the workflow of the member of the tenant, which core must keep, and gives its key. */
	private static String make(Instance instance, CloudTenant tenant, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(instance.mvc(), tenant.sessionJwt(),
				workflow.put("name", "Sync " + UUID.randomUUID()).toString()));
	}

	/** The workflow has 1 raw request, and the external system holds its answer when the test says it. */
	private static ObjectNode aRequestTo(String path) {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "%s%s" }
				""".formatted(external.url(), path));
	}

	/**
	 * 1 core instance of a test.
	 *
	 * @param mvc         sends its requests to this instance
	 * @param jobMessages the job messages that the engine of this instance gets
	 */
	private record Instance(ConfigurableApplicationContext application, MockMvcTester mvc,
			RecordedJobMessages jobMessages) {
	}

}
