package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.fake.MongoRelay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A test starts each application itself, because an application of the test class would start the runs of a downtime.
@ExtendWith(LocalMongo.Cleanup.class)
class ScheduleDowntimeTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String EACH_NIGHT = "0 30 2 * * *";

	/// In real time. A call of the database fails after 2 seconds, so 1 look or more fails in it.
	private static final Duration TIME_OF_THE_LOSS = Duration.ofSeconds(4);

	/// In real time. The driver of MongoDB finds the database again in this time.
	private static final Duration LONGEST_RETURN_OF_THE_DATABASE = Duration.ofSeconds(20);

	private static final MongoRelay RELAY = new MongoRelay();

	private static MongoClient client;

	/// Not through the relay.
	private static MongoTemplate mongo;

	@TempDir
	static Path dataDir;

	private ConfigurableApplicationContext application;

	@BeforeAll
	static void connectToTheDatabase() {
		client = MongoClients.create(LocalMongo.uriFor(ScheduleDowntimeTest.class));
		mongo = new MongoTemplate(client, LocalMongo.databaseFor(ScheduleDowntimeTest.class));
	}

	@AfterAll
	static void closeTheConnection() {
		client.close();
	}

	@BeforeEach
	void removeTheSchedulesAndThePauseOfTheLastTestAndSetTheClock() {
		mongo.getCollection("schedules").deleteMany(new Document());
		mongo.getCollection("tenant_settings").deleteMany(new Document());
		CLOCK.set(NOW);
	}

	@AfterEach
	void endTheLossAndTheApplication() {
		RELAY.restore();
		application.close();
	}

	@Test
	void onlyTheScheduleThatIsOnStarts1LateRunAndThenItsUsualOneWhenCoreStartsAfter3MissedTimes() {
		MockMvcTester before = start(LocalMongo.uriFor(ScheduleDowntimeTest.class));
		AdminSchedules admin = new AdminSchedules(before, mongo);
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		String workflowOfTheOther = admin.aWorkflowIn("Europe/Berlin");
		String on = admin.aScheduleOf(workflow, "Each night", EACH_NIGHT);
		String off = admin.aScheduleOf(workflowOfTheOther, "Each night", EACH_NIGHT);
		assertThat(ScheduleRequests.switchList(before, LoginRequests.sessionJwtOfTheDefaultAdmin(before),
				ScheduleRequests.switchBody(false, off))).as("the switch-off").hasStatus(HttpStatus.NO_CONTENT);
		application.close();
		CLOCK.set(Instant.parse("2030-01-05T12:00:00Z"));

		AdminSchedules adminAfter = new AdminSchedules(start(LocalMongo.uriFor(ScheduleDowntimeTest.class)), mongo);

		assertThat(adminAfter.awaitTheRunAt(workflow, "2030-01-05T01:30:00Z")).containsEntry("state", "completed")
			.containsEntry("requestedAt", "2030-01-05T12:00:00Z")
			.containsEntry("startBefore", "2030-01-05T13:00:00Z");
		adminAfter.assertStayTheOnlyDueTimesOf(workflow, "2030-01-05T01:30:00Z");
		assertThat(adminAfter.runsOf(workflowOfTheOther)).as("the runs of the schedule that is off").isEmpty();
		assertThat(adminAfter.read(on)).containsEntry("nextRunAt", "2030-01-06T01:30:00Z");

		CLOCK.set(Instant.parse("2030-01-06T01:30:00Z"));
		adminAfter.awaitTheRunAt(workflow, "2030-01-06T01:30:00Z");
		adminAfter.assertStayTheOnlyDueTimesOf(workflow, "2030-01-05T01:30:00Z", "2030-01-06T01:30:00Z");
		assertThat(adminAfter.runsOf(workflowOfTheOther)).as("the runs of the schedule that is off").isEmpty();
	}

	@Test
	void theScheduleStarts1LateRunAndThenItsUsualOneWhenTheDatabaseComesBackAfter3MissedTimes() {
		MockMvcTester mvc = start(LocalMongo.uriThrough(RELAY.port(), ScheduleDowntimeTest.class));
		AdminSchedules admin = new AdminSchedules(mvc, mongo);
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		String schedule = admin.aScheduleOf(workflow, "Each minute", "0 * * * * *");

		RELAY.cut();
		CLOCK.set(Instant.parse("2030-01-02T02:03:30Z"));
		await().during(TIME_OF_THE_LOSS)
			.atMost(LONGEST_RETURN_OF_THE_DATABASE)
			.untilAsserted(() -> assertThat(storedRunsOf(workflow)).as("the runs during the loss").isZero());
		RELAY.restore();
		await().atMost(LONGEST_RETURN_OF_THE_DATABASE)
			.untilAsserted(() -> assertThat(storedRunsOf(workflow)).as("the runs after the loss").isEqualTo(1L));

		assertThat(admin.awaitTheRunAt(workflow, "2030-01-02T02:03:00Z")).containsEntry("state", "completed");
		admin.assertStayTheOnlyDueTimesOf(workflow, "2030-01-02T02:03:00Z");
		assertThat(admin.read(schedule)).containsEntry("nextRunAt", "2030-01-02T02:04:00Z");
		CLOCK.set(Instant.parse("2030-01-02T02:04:00Z"));
		admin.awaitTheRunAt(workflow, "2030-01-02T02:04:00Z");
	}

	@Test
	void theScheduleStartsAtItsNextTimeOnlyWhenCoreStartsAgainDuringAPauseWith3MissedTimes() {
		MockMvcTester before = start(LocalMongo.uriFor(ScheduleDowntimeTest.class));
		AdminSchedules admin = new AdminSchedules(before, mongo);
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		String schedule = admin.aScheduleOf(workflow, "Each night", EACH_NIGHT);
		ScheduleRequests.setThePauseOfAllSchedules(before, true);
		application.close();
		CLOCK.set(Instant.parse("2030-01-05T12:00:00Z"));

		MockMvcTester after = start(LocalMongo.uriFor(ScheduleDowntimeTest.class));
		AdminSchedules.awaitTheStoredNextTime(mongo, schedule, "2030-01-06T01:30:00Z");
		assertThat(storedRunsOf(workflow)).as("the runs during the pause").isZero();
		ScheduleRequests.setThePauseOfAllSchedules(after, false);

		AdminSchedules adminAfter = new AdminSchedules(after, mongo);
		adminAfter.assertStayTheOnlyDueTimesOf(workflow);
		CLOCK.set(Instant.parse("2030-01-06T01:30:00Z"));
		adminAfter.awaitTheRunAt(workflow, "2030-01-06T01:30:00Z");
		assertThat(adminAfter.dueTimesOf(workflow)).as("the times with a run").containsExactly("2030-01-06T01:30:00Z");
	}

	private MockMvcTester start(String mongoUri) {
		application = CoreStartup.runAsAnInstance(CLOCK, dataDir, mongoUri);
		return CoreStartup.mvcOf(application);
	}

	private static long storedRunsOf(String workflow) {
		return mongo.getCollection(StoredRuns.COLLECTION).countDocuments(new Document("workflowKey", workflow));
	}

}
