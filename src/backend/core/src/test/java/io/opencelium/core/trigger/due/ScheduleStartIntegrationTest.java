package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.json.JSONException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.trigger.schedule.DueScheduleService;

import static io.opencelium.core.trigger.due.AdminSchedules.LONGEST_WAIT;
import static io.opencelium.core.trigger.due.AdminSchedules.TIME_OF_2_LOOKS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleStartIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(NOW);

	/// In real time: the 2 seconds of the rule, and the time that a slow computer needs more.
	private static final Duration LONGEST_WAY_TO_A_RUN = Duration.ofSeconds(4);

	private static final String SCHEDULES = "schedules";

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String BERLIN = "Europe/Berlin";

	private static final String IN_BERLIN = "{ \"timeZone\": \"Europe/Berlin\" }";

	private static final String TIME_ZONE_OF_THE_TENANT = "workflows.time-zone";

	private static final String FIRST_TIME = "2030-01-02T02:01:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:02:00Z";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleStartIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@MockitoSpyBean
	DueScheduleService dueSchedules;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	RecordedJobMessages jobMessages;

	private AdminSchedules admin;

	@BeforeEach
	void removeTheDataOfTheLastTestAndSetTheClock() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
		StoredRuns.removeEachWithoutATurn(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		CLOCK.set(NOW);
		admin = new AdminSchedules(mvc, mongo);
	}

	@AfterEach
	void letTheHeldTurnsGo() {
		jobMessages.reset();
	}

	@Test
	void theScheduleStarts1RunThatNamesItWhenItsTimeComes() {
		String workflow = admin.aWorkflowIn(BERLIN);
		String schedule = admin.aScheduleOf(workflow, "Each night", "0 30 2 * * *");
		CLOCK.set(Instant.parse("2030-01-03T01:29:59.999Z"));
		admin.assertStayTheOnlyDueTimesOf(workflow);

		CLOCK.set(Instant.parse("2030-01-03T01:30:01Z"));
		await().atMost(LONGEST_WAY_TO_A_RUN)
			.untilAsserted(() -> assertThat(admin.runsOf(workflow)).as("the runs of the workflow").hasSize(1));

		assertThat(admin.awaitTheRunAt(workflow, "2030-01-03T01:30:00Z")).containsEntry("state", "completed")
			.containsEntry("requestedAt", "2030-01-03T01:30:01Z")
			.containsEntry("startBefore", "2030-01-03T02:30:01Z")
			.containsEntry("startedBy", Map.of("kind", "schedule", "schedule", schedule, "name", "Each night", "dueAt",
					"2030-01-03T01:30:00Z"));
		admin.assertStayTheOnlyDueTimesOf(workflow, "2030-01-03T01:30:00Z");
		assertThat(admin.read(schedule)).containsEntry("enabled", true)
			.containsEntry("nextRunAt", "2030-01-04T01:30:00Z");
	}

	@Test
	void theRunUsesTheLastSavedVersionWhenTheWorkflowChangesAfterTheMakeOfTheSchedule() {
		String workflow = admin.aWorkflowIn(BERLIN);
		admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		String changed = AdminSchedules.workflowBody(IN_BERLIN);
		assertThat(WorkflowRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow, "\"1\"",
				changed)).as("the change of the workflow").hasStatusOk();

		CLOCK.set(Instant.parse(FIRST_TIME));

		assertThat(admin.awaitTheRunAt(workflow, FIRST_TIME)).containsEntry("state", "completed")
			.containsEntry("workflow", WorkflowRequests.fieldsOf("{ \"key\": \"" + workflow + "\", \"name\": \""
					+ WorkflowRequests.fieldsOf(changed).get("name") + "\", \"revision\": 2 }"));
	}

	/// The workflow has no time zone of its own. 02:30 is 21:30Z of the day before in Tashkent, and 01:30Z in Berlin.
	@Test
	void theScheduleStartsAtItsKeptTimeAndThenFollowsTheNewTimeZoneWhenTheTimeZoneOfTheTenantChanges() {
		SettingsRequests.set(mvc, TIME_ZONE_OF_THE_TENANT, "\"Asia/Tashkent\"");
		String workflow = admin.aWorkflowWith("{}");
		String schedule = admin.aScheduleOf(workflow, "Each night", "0 30 2 * * *");
		assertThat(admin.read(schedule)).as("the schedule before the change")
			.containsEntry("nextRunAt", "2030-01-02T21:30:00Z");
		SettingsRequests.set(mvc, TIME_ZONE_OF_THE_TENANT, "\"Europe/Berlin\"");

		CLOCK.set(Instant.parse("2030-01-02T21:30:00Z"));

		admin.awaitTheRunAt(workflow, "2030-01-02T21:30:00Z");
		admin.awaitTheNextTime(schedule, "2030-01-03T01:30:00Z");
	}

	@Test
	void theRunFailsWithOnlyOwnerLockedWhenTheOwnerOfTheWorkflowIsLocked() throws JSONException {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner);
		makeASchedule(owner, workflow);
		lock(owner);

		CLOCK.set(Instant.parse(FIRST_TIME));

		RunAssertions.assertFailed(admin.awaitTheRunAt(workflow, FIRST_TIME), "[ { \"code\": \"owner-locked\" } ]");
	}

	@Test
	void theRunCompletesWhenTheEditorWhoMadeTheScheduleIsLocked() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(owner);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit")))
			.as("the share of the workflow").hasStatusOk();
		makeASchedule(editor, workflow);
		lock(editor);

		CLOCK.set(Instant.parse(FIRST_TIME));

		assertThat(admin.awaitTheRunAt(workflow, FIRST_TIME)).containsEntry("state", "completed");
	}

	/// The turn of a run without a sender examines no lock of a sender, so a run of an OpenCelium user must not get it.
	@Test
	void onlyTheRunOfTheScheduleGetsItsTurnWhenAnOlderRunOfAnOpenCeliumUserHasNoSender() {
		String workflow = admin.aWorkflowIn(BERLIN);
		admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		RunRequests.holdTheTurns(mvc, jobMessages);
		String withoutASender = startDuringTheHold(admin.aWorkflowIn(BERLIN));
		assertThat(mongo.getCollection(StoredRuns.COLLECTION)
			.updateOne(new Document("_id", withoutASender), new Document("$unset", new Document("senderId", "")))
			.getModifiedCount()).as("the run records without a sender").isEqualTo(1L);

		CLOCK.set(Instant.parse(FIRST_TIME));
		awaitTheWaitingRunOf(workflow);
		jobMessages.letGo();

		assertThat(admin.awaitTheRunAt(workflow, FIRST_TIME)).containsEntry("state", "completed");
		assertThat(StoredRuns.find(mongo, withoutASender)).as("the stored run without a sender")
			.containsEntry("state", "waiting")
			.doesNotContainKey("turnAt");
	}

	/// The third schedule stays on: its run shows that core looked for the due schedules.
	@Test
	void theSchedulesStartNoRunWhileTheyAreOffAndNoLateRunWhenTheyAreOnAgain() {
		String firstWorkflow = admin.aWorkflowIn(BERLIN);
		String secondWorkflow = admin.aWorkflowIn(BERLIN);
		String workflowOfTheThird = admin.aWorkflowIn(BERLIN);
		String first = admin.aScheduleOf(firstWorkflow, "Each minute", EACH_MINUTE);
		String second = admin.aScheduleOf(secondWorkflow, "Each minute", EACH_MINUTE);
		admin.aScheduleOf(workflowOfTheThird, "Each minute", EACH_MINUTE);
		switchTheSchedules(false, first, second);

		CLOCK.set(Instant.parse("2030-01-02T02:03:30Z"));
		admin.awaitTheRunAt(workflowOfTheThird, "2030-01-02T02:03:00Z");
		admin.assertStayTheOnlyDueTimesOf(firstWorkflow);
		admin.assertStayTheOnlyDueTimesOf(secondWorkflow);

		switchTheSchedules(true, first, second);
		CLOCK.set(Instant.parse("2030-01-02T02:03:59Z"));
		admin.assertStayTheOnlyDueTimesOf(firstWorkflow);
		admin.assertStayTheOnlyDueTimesOf(secondWorkflow);

		CLOCK.set(Instant.parse("2030-01-02T02:04:00Z"));
		admin.awaitTheRunAt(firstWorkflow, "2030-01-02T02:04:00Z");
		admin.awaitTheRunAt(secondWorkflow, "2030-01-02T02:04:00Z");
		admin.assertStayTheOnlyDueTimesOf(firstWorkflow, "2030-01-02T02:04:00Z");
		admin.assertStayTheOnlyDueTimesOf(secondWorkflow, "2030-01-02T02:04:00Z");
	}

	enum Refusal {

		SECOND_START_SKIP, FULL_RUN_QUEUE

	}

	@ParameterizedTest
	@EnumSource
	void theScheduleGetsItsNextTimeAndNoRunForTheOldOneWhenTheDispatchRefusesTheStart(Refusal refusal) {
		String workflow = switch (refusal) {
			case SECOND_START_SKIP -> admin.aWorkflowWith("{ \"secondStart\": \"skip\" }");
			case FULL_RUN_QUEUE -> {
				SettingsRequests.set(mvc, "runs.max-waiting-per-workflow", "1");
				yield admin.aWorkflowIn(BERLIN);
			}
		};
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		RunRequests.holdTheTurns(mvc, jobMessages);
		String waiting = startDuringTheHold(workflow);

		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheNextTime(schedule, SECOND_TIME);
		assertThat(runIdsOf(workflow)).as("the runs after the refused start").containsExactly(waiting);
		jobMessages.letGo();
		assertThat(RunRequests.awaitTheEnd(mvc, waiting)).as("the older run").containsEntry("state", "completed");
		await().during(TIME_OF_2_LOOKS)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(runIdsOf(workflow)).as("the runs after the end of the older run")
				.containsExactly(waiting));
		StoredRuns.remove(mongo, waiting);

		CLOCK.set(Instant.parse(SECOND_TIME));
		assertThat(admin.awaitTheRunAt(workflow, SECOND_TIME)).containsEntry("state", "completed");
		admin.assertStayTheOnlyDueTimesOf(workflow, SECOND_TIME);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', nullValues = "null", textBlock = """
			{"cron": "0 0 8 * * *"} | Each minute | 0 0 8 * * * | true  | 2030-01-02T07:00:00Z
			{"enabled": false}      | Each minute | 0 * * * * * | false | null
			{"name": "New name"}    | New name    | 0 * * * * * | true  | 2030-01-02T02:02:00Z
			""")
	void theChangeOfAnOpenCeliumUserStaysWhenItComesBetweenTheStartAndTheWriteOfTheNextTime(String change,
			String name, String cron, boolean enabled, @Nullable String nextRunAt) {
		String workflow = admin.aWorkflowIn(BERLIN);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		AtomicBoolean written = doBeforeTheWriteOfTheNextTime(() -> assertThat(
				ScheduleRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), schedule, change))
			.as("the change").hasStatusOk());

		CLOCK.set(Instant.parse(FIRST_TIME));
		await().atMost(LONGEST_WAIT).untilTrue(written);

		await().during(TIME_OF_2_LOOKS)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(admin.read(schedule)).containsEntry("name", name)
				.containsEntry("cron", cron)
				.containsEntry("enabled", enabled)
				.containsEntry("nextRunAt", nextRunAt));
		admin.assertStayTheOnlyDueTimesOf(workflow, FIRST_TIME);
	}

	@Test
	void theScheduleStaysDeletedWhenItsDeleteComesBetweenTheStartAndTheWriteOfTheNextTime() {
		String workflow = admin.aWorkflowIn(BERLIN);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		AtomicBoolean written = doBeforeTheWriteOfTheNextTime(() -> assertThat(
				ScheduleRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), schedule))
			.as("the delete").hasStatus(HttpStatus.NO_CONTENT));

		CLOCK.set(Instant.parse(FIRST_TIME));
		await().atMost(LONGEST_WAIT).untilTrue(written);

		assertThat(mongo.getCollection(SCHEDULES).countDocuments()).as("the stored schedules").isZero();
		admin.assertStayTheOnlyDueTimesOf(workflow, FIRST_TIME);
	}

	@Test
	void theWaitingRunsOfTheSchedulesCompleteWhenTheirSchedulesChangeOrGoAway() {
		String ofTheChanged = admin.aWorkflowIn(BERLIN);
		String ofTheSwitchedOff = admin.aWorkflowIn(BERLIN);
		String ofTheDeleted = admin.aWorkflowIn(BERLIN);
		String changed = admin.aScheduleOf(ofTheChanged, "Each minute", EACH_MINUTE);
		String switchedOff = admin.aScheduleOf(ofTheSwitchedOff, "Each minute", EACH_MINUTE);
		String deleted = admin.aScheduleOf(ofTheDeleted, "Each minute", EACH_MINUTE);
		RunRequests.holdTheTurns(mvc, jobMessages);
		CLOCK.set(Instant.parse(FIRST_TIME));
		List.of(ofTheChanged, ofTheSwitchedOff, ofTheDeleted).forEach(this::awaitTheWaitingRunOf);
		List.of(changed, switchedOff, deleted).forEach(schedule -> admin.awaitTheNextTime(schedule, SECOND_TIME));

		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(ScheduleRequests.change(mvc, sessionJwt, changed,
				"{\"name\": \"Each morning\", \"cron\": \"0 0 8 * * *\"}")).as("the change").hasStatusOk();
		switchTheSchedules(false, switchedOff);
		assertThat(ScheduleRequests.delete(mvc, sessionJwt, deleted)).as("the delete")
			.hasStatus(HttpStatus.NO_CONTENT);
		jobMessages.letGo();

		assertThat(List.of(ofTheChanged, ofTheSwitchedOff, ofTheDeleted))
			.allSatisfy(workflow -> assertThat(admin.awaitTheRunAt(workflow, FIRST_TIME))
				.containsEntry("state", "completed")
				.extractingByKey("startedBy", InstanceOfAssertFactories.map(String.class, Object.class))
				.containsEntry("name", "Each minute"));
	}

	enum BrokenSchedule {

		/// Its rule has no more time in the next 10 years.
		WITHOUT_A_NEXT_TIME,

		/// The zone names of a new Java can differ from the ones of the Java that kept the workflow.
		WITH_AN_UNKNOWN_TIME_ZONE

	}

	@ParameterizedTest
	@EnumSource
	void onlyTheOtherScheduleStartsAtEachOfItsTimesWhen1ScheduleHasNoTimeToCalculate(BrokenSchedule state) {
		String brokenWorkflow = admin.aWorkflowIn(BERLIN);
		String broken = admin.aScheduleOf(brokenWorkflow, "Each minute", EACH_MINUTE);
		String workflow = admin.aWorkflowIn(BERLIN);
		admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		switch (state) {
			case WITHOUT_A_NEXT_TIME -> assertThat(mongo.getCollection(SCHEDULES)
				.updateOne(new Document("_id", broken), new Document("$set", new Document("nextRunAt", null)))
				.getModifiedCount()).as("the schedules without a next time").isEqualTo(1L);
			case WITH_AN_UNKNOWN_TIME_ZONE ->
				StoredWorkflows.setField(mongo, brokenWorkflow, "settings.timeZone", "Mars/Phobos");
		}

		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheRunAt(workflow, FIRST_TIME);
		CLOCK.set(Instant.parse(SECOND_TIME));
		admin.awaitTheRunAt(workflow, SECOND_TIME);

		admin.assertStayTheOnlyDueTimesOf(workflow, FIRST_TIME, SECOND_TIME);
		assertThat(admin.runsOf(brokenWorkflow)).as("the runs of the broken schedule").isEmpty();
	}

	/// Only before the first write. It runs on another thread, because a request has no tenant task around it.
	private AtomicBoolean doBeforeTheWriteOfTheNextTime(Runnable otherWrite) {
		AtomicBoolean first = new AtomicBoolean(true);
		AtomicBoolean written = new AtomicBoolean();
		willAnswer(call -> {
			if (!first.getAndSet(false)) {
				return call.callRealMethod();
			}
			CompletableFuture.runAsync(otherWrite).join();
			Object result = call.callRealMethod();
			written.set(true);
			return result;
		}).given(dueSchedules).keepNextTime(any(), any());
		return written;
	}

	private void awaitTheWaitingRunOf(String workflow) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(admin.runsOf(workflow)).as("the runs of the schedule")
				.singleElement()
				.satisfies(run -> assertThat(run).containsEntry("state", "waiting")));
	}

	private String startDuringTheHold(String workflow) {
		return RunRequests.startDuringAHold(mvc, jobMessages, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
	}

	private List<Object> runIdsOf(String workflow) {
		return admin.runsOf(workflow).stream().map(run -> run.get("run")).toList();
	}

	private void switchTheSchedules(boolean enabled, String... keys) {
		assertThat(ScheduleRequests.switchList(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				ScheduleRequests.switchBody(enabled, keys))).as("the switch").hasStatus(HttpStatus.NO_CONTENT);
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), AdminSchedules.workflowBody(IN_BERLIN)));
	}

	private void makeASchedule(LoggedInUser editor, String workflow) {
		ScheduleRequests.keyOf(ScheduleRequests.make(mvc, editor.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each minute", EACH_MINUTE, true)));
	}

	private void lock(LoggedInUser user) {
		MvcTestResult lock = UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(),
				"{\"locked\": true}");
		assertThat(lock).as("the lock").hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
