package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static io.opencelium.core.testsupport.ScheduleRequests.lastRun;
import static io.opencelium.core.trigger.due.AdminSchedules.LONGEST_WAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ScheduleRunsIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String BERLIN = "Europe/Berlin";

	private static final String EACH_MINUTE = "0 * * * * *";

	/// Its second time comes 1 hour after the first one.
	private static final String EACH_HOUR = "0 1 * * * *";

	private static final String FIRST_TIME = "2030-01-02T02:01:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:02:00Z";

	private static final String THIRD_TIME = "2030-01-02T02:03:00Z";

	private static final String FOURTH_TIME = "2030-01-02T02:04:00Z";

	private static final String FIFTH_TIME = "2030-01-02T02:05:00Z";

	private static final Pattern RUNS_IN_A_LATER_STAGE = Pattern.compile("(from|coll|\\$unionWith)=runs\\b");

	private static FakeExternalSystem external;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleRunsIntegrationTest.class, () -> dataDir);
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

	private AdminSchedules admin;

	@BeforeAll
	static void startTheExternalSystem() {
		external = new FakeExternalSystem();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		external.close();
	}

	@BeforeEach
	void removeTheDataOfTheLastTestAndSetTheClock() {
		mongo.getCollection("schedules").deleteMany(new Document());
		StoredRuns.removeEachWithoutATurn(mongo);
		CLOCK.set(NOW);
		admin = new AdminSchedules(mvc, mongo);
	}

	@AfterEach
	void letTheHeldRunsGo() {
		external.release();
		jobMessages.reset();
	}

	@Test
	void readNamesTheNewestRunAndCountsTheFailedRunsAfterTheLastCompletedOneWhenRunsOfTheScheduleEnd() {
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		assertShowsNoRun(schedule);

		letEachRequestFail();
		assertShows(schedule, lastRun(runAt(workflow, FIRST_TIME), FIRST_TIME, "failed"), 1);
		assertShows(schedule, lastRun(runAt(workflow, SECOND_TIME), SECOND_TIME, "failed"), 2);
		assertShows(schedule, lastRun(runAt(workflow, THIRD_TIME), THIRD_TIME, "failed"), 3);
		letEachRequestSucceed();
		assertShows(schedule, lastRun(runAt(workflow, FOURTH_TIME), FOURTH_TIME, "completed"), 0);
		letEachRequestFail();
		assertShows(schedule, lastRun(runAt(workflow, FIFTH_TIME), FIFTH_TIME, "failed"), 1);
	}

	@Test
	void readShowsTheLastRunWithoutAChangeOfTheFailedRunsInSequenceWhenItWaitsOrWasStopped() {
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		letEachRequestFail();
		runAt(workflow, FIRST_TIME);
		runAt(workflow, SECOND_TIME);

		RunRequests.holdTheTurns(mvc, jobMessages);
		String waiting = openRunAt(workflow, THIRD_TIME, "waiting");
		assertShows(schedule, lastRun(waiting, THIRD_TIME, "waiting"), 2);
		assertThat(RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), waiting)).as("the stop")
			.hasStatus(HttpStatus.ACCEPTED);
		assertShows(schedule, lastRun(waiting, THIRD_TIME, "stopped"), 2);
		jobMessages.letGo();

		assertShows(schedule, lastRun(runAt(workflow, FOURTH_TIME), FOURTH_TIME, "failed"), 3);
	}

	enum EndByTheTime {

		LATEST_START_TIME, LOST_PROCESS

	}

	/// Nothing writes such an end, so the run record still shows a run that waits or is open.
	@ParameterizedTest
	@EnumSource
	void readAndListShowAFailedRunWhenOnlyTheTimeGivesItsEnd(EndByTheTime end) {
		letEachRequestSucceed();
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String schedule = admin.aScheduleOf(workflow, "Each hour", EACH_HOUR);
		String run = switch (end) {
			case LATEST_START_TIME -> {
				RunRequests.holdTheTurns(mvc, jobMessages);
				String waiting = openRunAt(workflow, FIRST_TIME, "waiting");
				admin.awaitTheNextTime(schedule, "2030-01-02T03:01:00Z");
				assertThat(admin.change(schedule, "{\"enabled\": false}")).as("the schedule without a later run")
					.containsEntry("enabled", false);
				CLOCK.set(Instant.parse("2030-01-02T03:01:00Z"));
				yield waiting;
			}
			case LOST_PROCESS -> {
				external.holdAnswers();
				String lost = StoredRuns.loseTheProcessOf(mongo, openRunAt(workflow, FIRST_TIME, "running"));
				CLOCK.set(Instant.parse("2030-01-02T02:07:00Z"));
				yield lost;
			}
		};

		assertShows(schedule, lastRun(run, FIRST_TIME, "failed"), 1);
		assertThat(admin.list()).as("the list").containsExactly(admin.read(schedule));
	}

	@Test
	void failedInSequenceIs100WhenMoreThanThe100NewestRunsFailedAfterACompletedRun() {
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		letEachRequestSucceed();
		runAt(workflow, FIRST_TIME);
		letEachRequestFail();
		String failed = runAt(workflow, SECOND_TIME);
		assertThat(admin.change(schedule, "{\"enabled\": false}")).as("the schedule without a later run")
			.containsEntry("enabled", false);
		CLOCK.set(Instant.parse("2030-01-02T06:00:00Z"));

		String number99 = StoredRuns.keepLaterRunsOfTheSchedule(mongo, failed, 98);
		assertShows(schedule, lastRun(number99, "2030-01-02T03:40:00Z", "failed"), 99);
		String number100 = StoredRuns.keepLaterRunsOfTheSchedule(mongo, number99, 1);
		assertShows(schedule, lastRun(number100, "2030-01-02T03:41:00Z", "failed"), 100);
		String number130 = StoredRuns.keepLaterRunsOfTheSchedule(mongo, number100, 30);
		assertShows(schedule, lastRun(number130, "2030-01-02T04:11:00Z", "failed"), 100);
	}

	/// The run of the OpenCelium user is the newest one of the workflow.
	@Test
	void listGivesEachScheduleOnlyItsOwnRunsWhenTheWorkflowHasOtherSchedulesAndARunOfAnOpenCeliumUser() {
		String failing = admin.aWorkflowWithARequestTo(external.url());
		String completing = admin.aWorkflowIn(BERLIN);
		String first = admin.aScheduleOf(failing, "First", "0 1,2 * * * *");
		String second = admin.aScheduleOf(failing, "Second", "0 3 * * * *");
		String withoutARun = admin.aScheduleOf(failing, "Without a run", "0 30 * * * *");
		String completed = admin.aScheduleOf(completing, "Completed", "0 3 * * * *");
		letEachRequestFail();
		runAt(failing, FIRST_TIME);
		String ofTheFirst = runAt(failing, SECOND_TIME);
		String ofTheSecond = runAt(failing, THIRD_TIME);
		String ofTheCompleted = runAt(completing, THIRD_TIME);
		CLOCK.set(Instant.parse("2030-01-02T02:03:30Z"));
		assertThat(RunRequests.startAndAwaitTheEnd(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), failing))
			.as("the run of the OpenCelium user").containsEntry("state", "failed");

		List<Map<String, @Nullable Object>> list = admin.list();

		assertThat(list).as("the list")
			.extracting(entry -> entry.get("key"), entry -> entry.get("lastRun"), entry -> entry.get("failedInSequence"))
			.containsExactlyInAnyOrder(tuple(first, lastRun(ofTheFirst, SECOND_TIME, "failed"), 2),
					tuple(second, lastRun(ofTheSecond, THIRD_TIME, "failed"), 1), tuple(withoutARun, null, 0),
					tuple(completed, lastRun(ofTheCompleted, THIRD_TIME, "completed"), 0));
		assertThat(list).allSatisfy(entry -> assertThat(entry).isEqualTo(admin.read((String) entry.get("key"))));
	}

	@Test
	void changeGivesTheLastRunAndTheFailedRunsInSequenceWhenItChangesTheCronRule() {
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		letEachRequestFail();
		String failed = runAt(workflow, FIRST_TIME);

		Map<String, @Nullable Object> change = admin.change(schedule, "{\"cron\": \"" + EACH_HOUR + "\"}");

		assertThat(change).as("the response of the change")
			.containsEntry("lastRun", lastRun(failed, FIRST_TIME, "failed"))
			.containsEntry("failedInSequence", 1)
			.isEqualTo(admin.read(schedule));
	}

	static Stream<Named<BiConsumer<MongoTemplate, String>>> damages() {
		return Stream.of(Named.of("no time of the request", with("{\"$unset\": {\"requestedAt\": 1}}")),
				Named.of("an unknown state", with("{\"$set\": {\"state\": \"unknown\"}}")),
				Named.of("a run that waits without a latest start time",
						with("{\"$set\": {\"state\": \"waiting\"}, \"$unset\": {\"startBefore\": 1, \"turnAt\": 1}}")),
				Named.of("texts in place of the times", StoredRuns::damageTheTimes));
	}

	private static BiConsumer<MongoTemplate, String> with(String change) {
		return (mongo, run) -> assertThat(mongo.getCollection(StoredRuns.COLLECTION)
			.updateOne(new Document("_id", run), Document.parse(change))
			.getModifiedCount()).as("the damaged run records").isEqualTo(1L);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("damages")
	void readListAndChangeLeaveOutADamagedRunAndTheLogNamesIt1Time(BiConsumer<MongoTemplate, String> damage,
			CapturedOutput output) {
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		String another = admin.aScheduleOf(workflow, "Third minute", "0 3 * * * *");
		letEachRequestFail();
		runAt(workflow, FIRST_TIME);
		String readable = runAt(workflow, SECOND_TIME);
		admin.switchTo(false, another);
		String damaged = runAt(workflow, THIRD_TIME);
		admin.awaitTheNextTime(schedule, FOURTH_TIME);
		damage.accept(mongo, damaged);

		assertShows(schedule, lastRun(readable, SECOND_TIME, "failed"), 2);
		assertThat(admin.list()).as("the list").containsExactly(admin.read(schedule), admin.read(another));
		assertThat(admin.change(schedule, "{\"name\": \"New name\"}")).as("the response of the change")
			.containsEntry("name", "New name")
			.isEqualTo(admin.read(schedule));

		assertThat(output.getAll().lines().filter(line -> line.contains(damaged) && line.contains("damaged")))
			.as("the lines of the application log with the damaged run")
			.hasSize(1);
	}

	@Test
	void readShowsNoRunWhenTheOnlyRunIsDamaged() {
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		letEachRequestFail();
		StoredRuns.damageTheTimes(mongo, runAt(workflow, FIRST_TIME));

		assertShowsNoRun(schedule);
	}

	/// The self-host mode has only 1 tenant, so the test moves the stored run to another one.
	@Test
	void readAndListShowNoRunWhenTheRunBelongsToAnotherTenant() {
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		letEachRequestFail();
		String run = runAt(workflow, FIRST_TIME);
		assertShows(schedule, lastRun(run, FIRST_TIME, "failed"), 1);

		StoredRuns.moveToAnotherTenant(mongo, run);

		assertShowsNoRun(schedule);
		assertThat(admin.list()).as("the list").containsExactly(admin.read(schedule));
	}

	/// An aggregation can also examine the document of each schedule, so the limits are 10 above 100 for each schedule.
	@Test
	void readAndListExamineOnlyTheNewest100RunRecordsOfEachScheduleWhenEachOneHas150() {
		String workflow = admin.aWorkflowWithARequestTo(external.url());
		String first = admin.aScheduleOf(workflow, "First", "0 1 * * * *");
		String second = admin.aScheduleOf(workflow, "Second", "0 2 * * * *");
		letEachRequestFail();
		String ofTheFirst = runAt(workflow, FIRST_TIME);
		String ofTheSecond = runAt(workflow, SECOND_TIME);
		admin.switchTo(false, first);
		admin.switchTo(false, second);
		CLOCK.set(Instant.parse("2030-01-02T06:00:00Z"));
		Map<String, @Nullable Object> lastOfTheFirst = lastRun(
				StoredRuns.keepLaterRunsOfTheSchedule(mongo, ofTheFirst, 149), "2030-01-02T04:30:00Z", "failed");
		Map<String, @Nullable Object> lastOfTheSecond = lastRun(
				StoredRuns.keepLaterRunsOfTheSchedule(mongo, ofTheSecond, 149), "2030-01-02T04:31:00Z", "failed");
		List<String> schedules = List.of(first, second);

		long forTheRead = runRecordsExaminedDuring(() -> assertShows(first, lastOfTheFirst, 100), schedules);
		long forTheList = runRecordsExaminedDuring(() -> assertThat(admin.list()).as("the list")
			.extracting(entry -> entry.get("key"), entry -> entry.get("lastRun"),
					entry -> entry.get("failedInSequence"))
			.containsExactlyInAnyOrder(tuple(first, lastOfTheFirst, 100), tuple(second, lastOfTheSecond, 100)),
				schedules);

		assertThat(forTheRead).as("the run records that the database examines for the read").isLessThanOrEqualTo(110L);
		assertThat(forTheList).as("the run records that the database examines for the list").isLessThanOrEqualTo(220L);
	}

	private long runRecordsExaminedDuring(Runnable request, List<String> schedules) {
		mongo.getCollection("system.profile").drop();
		mongo.getDb().runCommand(new Document("profile", 2));
		try {
			request.run();
		}
		finally {
			mongo.getDb().runCommand(new Document("profile", 0));
		}
		List<Document> reads = mongo.getCollection("system.profile")
			.find(new Document("docsExamined", new Document("$exists", true)))
			.into(new ArrayList<>())
			.stream()
			.filter(operation -> readsTheRunsOf(schedules, operation))
			.toList();
		assertThat(reads).as("the recorded reads of the run records").isNotEmpty();
		return reads.stream().mapToLong(read -> read.get("docsExamined", Number.class).longValue()).sum();
	}

	/// The timers of core also read the run records, but without a schedule key. An aggregation of another collection has
	/// the run records only in a later stage, and the profiler counts them there too.
	private boolean readsTheRunsOf(List<String> schedules, Document operation) {
		String text = operation.toString();
		return operation.getString("ns").equals(mongo.getDb().getName() + "." + StoredRuns.COLLECTION)
				? schedules.stream().anyMatch(text::contains) : RUNS_IN_A_LATER_STAGE.matcher(text).find();
	}

	private void letEachRequestFail() {
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(serverError()));
	}

	private void letEachRequestSucceed() {
		external.server().resetAll();
		external.server().stubFor(any(anyUrl()).willReturn(noContent()));
	}

	private String runAt(String workflow, String time) {
		CLOCK.set(Instant.parse(time));
		return (String) admin.awaitTheRunAt(workflow, time).get("run");
	}

	private String openRunAt(String workflow, String time, String state) {
		CLOCK.set(Instant.parse(time));
		return (String) await().atMost(LONGEST_WAIT)
			.until(() -> admin.runsOf(workflow)
				.stream()
				.filter(run -> state.equals(run.get("state")) && time.equals(run.get("requestedAt")))
				.toList(), runs -> runs.size() == 1)
			.getFirst()
			.get("run");
	}

	private void assertShows(String schedule, Map<String, @Nullable Object> lastRun, int failedInSequence) {
		assertThat(admin.read(schedule)).as("the schedule")
			.containsEntry("lastRun", lastRun)
			.containsEntry("failedInSequence", failedInSequence);
	}

	private void assertShowsNoRun(String schedule) {
		assertThat(admin.read(schedule)).as("the schedule")
			.containsEntry("lastRun", null)
			.containsEntry("failedInSequence", 0);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
