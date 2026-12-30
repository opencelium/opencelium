package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.testsupport.CloudStart;
import io.opencelium.core.testsupport.CloudTenant;
import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.MongoRelay;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;

import static io.opencelium.core.trigger.due.AdminSchedules.LONGEST_WAIT;
import static io.opencelium.core.trigger.due.AdminSchedules.TIME_OF_2_LOOKS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/// The database of the test class is the system database, and each tenant has a database of its own. A session JWT of a
/// tenant is valid for 15 minutes on the clock of the test, so all times of a test are in the first 15 minutes.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleCloudTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String SCHEDULES = "schedules";

	private static final String SCHEDULE_TIMES = "schedule_times";

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String AT_10_PAST = "0 10 * * * *";

	private static final String FIRST_TIME = "2030-01-02T02:01:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:02:00Z";

	private static final String THIRD_TIME = "2030-01-02T02:03:00Z";

	private static final int SCHEDULES_OF_A_TENANT = 5;

	private static final MongoRelay RELAY = new MongoRelay();

	private static final TenantDatabases DATABASES = new TenantDatabases();

	/// Gives the tenants of each test an ID of their own.
	private static int tests;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		CloudStart.register(registry, ScheduleCloudTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@TestBean
	MongoConnectionResolver mongoConnectionResolver;

	static MongoConnectionResolver mongoConnectionResolver() {
		return DATABASES;
	}

	@Autowired
	MockMvcTester mvc;

	/// Of the system database.
	@Autowired
	MongoTemplate mongo;

	@Autowired
	MongoClient client;

	private final List<CloudTenant> tenants = new ArrayList<>();

	private @Nullable ConfigurableApplicationContext secondInstance;

	private CloudTenant acme;

	private CloudTenant globex;

	@BeforeEach
	void setTheClockAndMakeTheTenants(@Autowired ApplicationContext application) {
		CLOCK.set(NOW);
		tests++;
		acme = aTenant(application, "acme-" + tests);
		globex = aTenant(application, "globex-" + tests);
	}

	private CloudTenant aTenant(ApplicationContext application, String id) {
		CloudTenant tenant = CloudTenant.withAMember(application, id);
		tenants.add(tenant);
		return tenant;
	}

	@AfterEach
	void endTheLossAndTheSecondInstanceAndRemoveTheSchedules() {
		RELAY.restore();
		if (secondInstance != null) {
			secondInstance.close();
		}
		tenants.forEach(tenant -> databaseOf(tenant).getCollection(SCHEDULES).deleteMany(new Document()));
		mongo.getCollection(SCHEDULE_TIMES).deleteMany(new Document());
	}

	@AfterAll
	static void dropTheDatabasesOfTheTenants() {
		CloudTenant.dropTheDatabases(ScheduleCloudTest.class);
	}

	/// At 02:05:30, each schedule missed 4 times, and only the last one of them gets a run.
	@Test
	void theScheduleOfEachTenantStarts1RunOfItsOwnWorkflowAtEachTimeAnd1LateRunAfterMissedTimes() {
		String workflowOfAcme = aWorkflowOf(acme);
		String workflowOfGlobex = aWorkflowOf(globex);
		String ofAcme = aScheduleOf(acme, workflowOfAcme, EACH_MINUTE);
		String ofGlobex = aScheduleOf(globex, workflowOfGlobex, EACH_MINUTE);
		assertStayTheOnlyRuns(acme);

		CLOCK.set(Instant.parse(FIRST_TIME));
		awaitTheRuns(acme, tuple(workflowOfAcme, ofAcme, FIRST_TIME));
		awaitTheRuns(globex, tuple(workflowOfGlobex, ofGlobex, FIRST_TIME));
		CLOCK.set(Instant.parse("2030-01-02T02:05:30Z"));
		awaitTheRuns(acme, tuple(workflowOfAcme, ofAcme, FIRST_TIME),
				tuple(workflowOfAcme, ofAcme, "2030-01-02T02:05:00Z"));
		awaitTheRuns(globex, tuple(workflowOfGlobex, ofGlobex, FIRST_TIME),
				tuple(workflowOfGlobex, ofGlobex, "2030-01-02T02:05:00Z"));

		assertStayTheOnlyRuns(acme, tuple(workflowOfAcme, ofAcme, FIRST_TIME),
				tuple(workflowOfAcme, ofAcme, "2030-01-02T02:05:00Z"));
		assertThat(runIdsOf(acme)).allSatisfy(run -> {
			awaitTheCompletedRun(acme, run);
			assertThat(RunRequests.read(mvc, globex.sessionJwt(), run)).as("the read by the other tenant")
				.hasStatus(HttpStatus.NOT_FOUND);
		});
		assertThat(ScheduleRequests.read(mvc, globex.sessionJwt(), ofAcme)).as("the schedule for the other tenant")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(StoredRuns.count(mongo)).as("the runs in the system database").isZero();
	}

	/// Core asks for the database of a tenant before each read and each write in it.
	@Test
	void theDatabaseOfATenantGetsNoRequestUntilTheTimeOfItsScheduleWhenTheScheduleOfAnotherTenantStarts() {
		String workflowOfAcme = aWorkflowOf(acme);
		String workflowOfGlobex = aWorkflowOf(globex);
		String ofAcme = aScheduleOf(acme, workflowOfAcme, EACH_MINUTE);
		String ofGlobex = aScheduleOf(globex, workflowOfGlobex, AT_10_PAST);
		DATABASES.forgetTheRequests();

		CLOCK.set(Instant.parse(FIRST_TIME));
		awaitTheRuns(acme, tuple(workflowOfAcme, ofAcme, FIRST_TIME));
		CLOCK.set(Instant.parse(SECOND_TIME));
		awaitTheRuns(acme, tuple(workflowOfAcme, ofAcme, FIRST_TIME), tuple(workflowOfAcme, ofAcme, SECOND_TIME));

		assertThat(DATABASES.requests()).as("the tenants whose database core used").contains(acme.id())
			.doesNotContain(globex.id());
		CLOCK.set(Instant.parse("2030-01-02T02:10:00Z"));
		awaitTheRuns(globex, tuple(workflowOfGlobex, ofGlobex, "2030-01-02T02:10:00Z"));
	}

	/// Only the tenant, its time and a random mark leave the database of the tenant.
	@Test
	void theSystemDatabaseHoldsOnlyTheEarliestTimeOfEachTenantAndNoScheduleWhen2TenantsHaveSchedules() {
		aScheduleOf(acme, aWorkflowOf(acme), AT_10_PAST);
		aScheduleOf(acme, aWorkflowOf(acme), EACH_MINUTE);
		aScheduleOf(globex, aWorkflowOf(globex), AT_10_PAST);

		List<Document> entries = mongo.getCollection(SCHEDULE_TIMES).find().into(new ArrayList<>());
		entries.forEach(entry -> entry.remove("_class"));

		assertThat(entries).as("the entries")
			.extracting(entry -> entry.getString("_id"), entry -> entry.getDate("nextRunAt").toInstant().toString())
			.containsExactlyInAnyOrder(tuple(acme.id().value(), FIRST_TIME),
					tuple(globex.id().value(), "2030-01-02T02:10:00Z"));
		assertThat(entries).allSatisfy(
				entry -> assertThat(entry.keySet()).containsExactlyInAnyOrder("_id", "nextRunAt", "lastWrite"));
		assertThat(mongo.collectionExists(SCHEDULES)).as("schedules in the system database").isFalse();
	}

	enum Loss {

		/// Each call of the database fails.
		DOWN,

		/// Each call of the database waits, and it never ends during the loss.
		WITHOUT_AN_ANSWER

	}

	@ParameterizedTest
	@EnumSource
	void theOtherTenantStartsAtEachTimeAndTheFirstOneStarts1LateRunLaterWhenTheDatabaseOfTheFirstOneIsLost(Loss loss,
			@Autowired ApplicationContext application) {
		CloudTenant lost = aTenant(application, TenantDatabases.THROUGH_THE_RELAY + tests);
		String workflowOfTheLost = aWorkflowOf(lost);
		String workflowOfGlobex = aWorkflowOf(globex);
		String ofTheLost = aScheduleOf(lost, workflowOfTheLost, EACH_MINUTE);
		String ofGlobex = aScheduleOf(globex, workflowOfGlobex, EACH_MINUTE);
		switch (loss) {
			case DOWN -> RELAY.cut();
			case WITHOUT_AN_ANSWER -> RELAY.freeze();
		}

		CLOCK.set(Instant.parse(FIRST_TIME));
		awaitTheRuns(globex, tuple(workflowOfGlobex, ofGlobex, FIRST_TIME));
		CLOCK.set(Instant.parse(SECOND_TIME));
		awaitTheRuns(globex, tuple(workflowOfGlobex, ofGlobex, FIRST_TIME),
				tuple(workflowOfGlobex, ofGlobex, SECOND_TIME));
		assertThat(runIdsOf(lost)).as("the runs during the loss").isEmpty();
		RELAY.restore();

		await().atMost(LONGEST_WAIT.multipliedBy(2))
			.untilAsserted(() -> assertThat(runIdsOf(lost)).as("the runs after the loss").hasSize(1));
		assertStayTheOnlyRuns(lost, tuple(workflowOfTheLost, ofTheLost, SECOND_TIME));
	}

	@Test
	void onlyTheScheduleOfTheOtherTenantStartsWhenTheSchedulesOf1TenantArePaused() {
		String workflowOfGlobex = aWorkflowOf(globex);
		String ofAcme = aScheduleOf(acme, aWorkflowOf(acme), EACH_MINUTE);
		String ofGlobex = aScheduleOf(globex, workflowOfGlobex, EACH_MINUTE);
		pauseTheSchedulesOf(acme);

		CLOCK.set(Instant.parse(FIRST_TIME));
		awaitTheRuns(globex, tuple(workflowOfGlobex, ofGlobex, FIRST_TIME));
		AdminSchedules.awaitTheStoredNextTime(databaseOf(acme), ofAcme, SECOND_TIME);

		assertThat(runIdsOf(acme)).as("the runs of the tenant with the pause").isEmpty();
		assertThat(readSchedule(acme, ofAcme)).containsEntry("paused", true);
		assertThat(readSchedule(globex, ofGlobex)).containsEntry("paused", false);
	}

	/// The other schedule of the tenant shows that core looked for the due schedules.
	@Test
	void aScheduleStartsNoRunWhenItNamesTheWorkflowOfAnotherTenant() {
		String workflowOfAcme = aWorkflowOf(acme);
		String workflowOfGlobex = aWorkflowOf(globex);
		String wrong = aScheduleOf(acme, workflowOfAcme, EACH_MINUTE);
		String correct = aScheduleOf(acme, workflowOfAcme, EACH_MINUTE);
		assertThat(databaseOf(acme).getCollection(SCHEDULES)
			.updateOne(new Document("_id", wrong), new Document("$set", new Document("workflowKey", workflowOfGlobex)))
			.getModifiedCount()).as("the schedules of the other workflow").isEqualTo(1L);

		CLOCK.set(Instant.parse(FIRST_TIME));

		awaitTheRuns(acme, tuple(workflowOfAcme, correct, FIRST_TIME));
		assertStayTheOnlyRuns(acme, tuple(workflowOfAcme, correct, FIRST_TIME));
		assertThat(runIdsOf(globex)).as("the runs of the other tenant").isEmpty();
	}

	@Test
	void bothInstancesTogetherStart1RunForEachScheduleOfEachTenantAtEachTime() {
		String workflowOfAcme = aWorkflowOf(acme);
		String workflowOfGlobex = aWorkflowOf(globex);
		List<String> ofAcme = schedulesOf(acme, workflowOfAcme);
		List<String> ofGlobex = schedulesOf(globex, workflowOfGlobex);
		secondInstance = CoreStartup.runAsACloudInstance(CLOCK, dataDir, LocalMongo.uriFor(ScheduleCloudTest.class),
				DATABASES, new RecordedJobMessages());
		assertThat(mongo.getCollection(SCHEDULE_TIMES).countDocuments(new Document("_id", "self-host-tenant")))
			.as("the entries of the self-host tenant after the start")
			.isZero();

		List<String> untilNow = new ArrayList<>();
		for (String time : List.of(FIRST_TIME, SECOND_TIME, THIRD_TIME)) {
			CLOCK.set(Instant.parse(time));
			untilNow.add(time);
			awaitTheRuns(acme, eachOf(workflowOfAcme, ofAcme, untilNow));
			awaitTheRuns(globex, eachOf(workflowOfGlobex, ofGlobex, untilNow));
		}

		assertStayTheOnlyRuns(acme, eachOf(workflowOfAcme, ofAcme, untilNow));
		assertStayTheOnlyRuns(globex, eachOf(workflowOfGlobex, ofGlobex, untilNow));
	}

	private List<String> schedulesOf(CloudTenant tenant, String workflow) {
		return IntStream.range(0, SCHEDULES_OF_A_TENANT)
			.mapToObj(_ -> aScheduleOf(tenant, workflow, EACH_MINUTE))
			.toList();
	}

	private static Tuple[] eachOf(String workflow, List<String> schedules, List<String> times) {
		return schedules.stream()
			.flatMap(schedule -> times.stream().map(time -> tuple(workflow, schedule, time)))
			.toArray(Tuple[]::new);
	}

	private String aWorkflowOf(CloudTenant tenant) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, tenant.sessionJwt(),
				AdminSchedules.workflowBody("{ \"timeZone\": \"Europe/Berlin\" }")));
	}

	private String aScheduleOf(CloudTenant tenant, String workflow, String cron) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, tenant.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each time", cron, true)));
	}

	/// In the cloud mode, no OpenCelium user can change a setting, so the test writes the form of the settings service.
	private void pauseTheSchedulesOf(CloudTenant tenant) {
		String id = tenant.id().value();
		databaseOf(tenant).getCollection("tenant_settings")
			.insertOne(new Document("_id", id).append("tenantId", id)
				.append("values", new Document("workflows", new Document("schedules-paused", true))));
	}

	private Map<String, @Nullable Object> readSchedule(CloudTenant tenant, String schedule) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, tenant.sessionJwt(), schedule));
	}

	/// Each tuple has the workflow key, the schedule key and the time of 1 run.
	private void awaitTheRuns(CloudTenant tenant, Tuple... runs) {
		await().atMost(LONGEST_WAIT).untilAsserted(() -> assertTheRuns(tenant, runs));
	}

	private void assertStayTheOnlyRuns(CloudTenant tenant, Tuple... runs) {
		await().during(TIME_OF_2_LOOKS).atMost(LONGEST_WAIT).untilAsserted(() -> assertTheRuns(tenant, runs));
	}

	private void assertTheRuns(CloudTenant tenant, Tuple... runs) {
		assertThat(runIdsOf(tenant)).as("the runs of %s", tenant.id())
			.map(run -> read(tenant, run))
			.extracting("workflow.key", "startedBy.schedule", "startedBy.dueAt")
			.containsExactlyInAnyOrder(runs);
	}

	private void awaitTheCompletedRun(CloudTenant tenant, String run) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(read(tenant, run)).as("the run").containsEntry("state", "completed"));
	}

	private Map<String, Object> read(CloudTenant tenant, String run) {
		MvcTestResult read = RunRequests.read(mvc, tenant.sessionJwt(), run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	/// Each run record in the database of the tenant. This asks core for nothing.
	private List<String> runIdsOf(CloudTenant tenant) {
		return databaseOf(tenant).getCollection(StoredRuns.COLLECTION)
			.find()
			.map(stored -> stored.getString("_id"))
			.into(new ArrayList<>());
	}

	/// Not through the relay.
	private MongoTemplate databaseOf(CloudTenant tenant) {
		return tenant.mongo(client, ScheduleCloudTest.class);
	}

	/// Core asks it for the database of a tenant, as it will ask the tenant catalog.
	private static final class TenantDatabases implements MongoConnectionResolver {

		/// The start of the ID of each tenant whose database is behind the relay.
		private static final String THROUGH_THE_RELAY = "lost-";

		private final MongoConnectionResolver databases = CloudTenant.databasesFor(ScheduleCloudTest.class);

		private final List<TenantId> requests = new CopyOnWriteArrayList<>();

		@Override
		public MongoConnection resolve(TenantId tenant) {
			requests.add(tenant);
			MongoConnection database = databases.resolve(tenant);
			return tenant.value().startsWith(THROUGH_THE_RELAY) ? new MongoConnection(
					new ConnectionString(LocalMongo.uriThrough(RELAY.port(), ScheduleCloudTest.class)),
					database.databaseName()) : database;
		}

		private void forgetTheRequests() {
			requests.clear();
		}

		private List<TenantId> requests() {
			return List.copyOf(requests);
		}

	}

}
