package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.trigger.schedule.DueScheduleService;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static io.opencelium.core.testsupport.ScheduleRequests.lastRun;
import static io.opencelium.core.testsupport.ScheduleRequests.noSkippedStart;
import static io.opencelium.core.testsupport.ScheduleRequests.skipped;
import static io.opencelium.core.trigger.due.AdminSchedules.LONGEST_WAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleSkipIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String BERLIN = "Europe/Berlin";

	private static final String SKIP = "{ \"secondStart\": \"skip\", \"timeZone\": \"Europe/Berlin\" }";

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String FIRST_TIME = "2030-01-02T02:01:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:02:00Z";

	private static final String THIRD_TIME = "2030-01-02T02:03:00Z";

	private static final String FOURTH_TIME = "2030-01-02T02:04:00Z";

	private static final String RUN_SKIPPED = "run-skipped";

	private static final String TOO_MANY_WAITING = "too-many-waiting";

	private static final Set<String> FIELDS_OF_AN_EARLIER_VERSION = Set.of("_id", "tenantId", "workflowKey", "name",
			"cron", "enabled", "nextRunAt", "_class");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleSkipIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@MockitoSpyBean
	DueScheduleService dueSchedules;

	@MockitoSpyBean
	WorkflowsForTriggers workflows;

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
		mongo.getCollection("schedules").deleteMany(new Document());
		StoredRuns.removeEachWithoutATurn(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		CLOCK.set(NOW);
		admin = new AdminSchedules(mvc, mongo);
	}

	@AfterEach
	void letTheHeldRunsGo() {
		jobMessages.reset();
	}

	@Test
	void readAndListCountEachSkippedStartWithoutARunRecordWhenARunOfTheWorkflowIsOpen() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		String open = holdTheRunOfTheFirstTime(workflow, schedule);
		assertThat(admin.read(schedule)).as("the schedule before the first skipped start")
			.containsEntry("skipped", noSkippedStart());

		CLOCK.set(Instant.parse(SECOND_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(1, SECOND_TIME, RUN_SKIPPED));
		admin.assertKeepsTheSkippedStarts(schedule, skipped(1, SECOND_TIME, RUN_SKIPPED));
		CLOCK.set(Instant.parse(THIRD_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(2, THIRD_TIME, RUN_SKIPPED));

		Map<String, @Nullable Object> read = admin.read(schedule);
		assertThat(read).containsEntry("lastRun", lastRun(open, FIRST_TIME, "waiting"))
			.containsEntry("failedInSequence", 0)
			.containsEntry("nextRunAt", FOURTH_TIME);
		assertThat(admin.list()).as("the list").containsExactly(read);
		assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(FIRST_TIME);
	}

	@Test
	void readAndListShowNoSkippedStartAndTheNextOneCounts1WhenAnEarlierVersionStoredTheSchedule() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		holdTheRunOfTheFirstTime(workflow, schedule);
		keepOnlyTheFieldsOfAnEarlierVersion(schedule);

		Map<String, @Nullable Object> read = admin.read(schedule);
		assertThat(read).containsEntry("skipped", noSkippedStart()).containsEntry("nextRunAt", SECOND_TIME);
		assertThat(admin.list()).as("the list").containsExactly(read);

		CLOCK.set(Instant.parse("2030-01-02T02:02:01Z"));
		admin.awaitTheSkippedStarts(schedule, skipped(1, "2030-01-02T02:02:01Z", RUN_SKIPPED));
		assertThat(admin.read(schedule)).containsEntry("nextRunAt", THIRD_TIME);
	}

	@Test
	void skippedStaysWhenTheNextStartGivesARun() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		String open = holdTheRunOfTheFirstTime(workflow, schedule);
		skipTheStartOfTheSecondTime(schedule);
		jobMessages.letGo();
		assertThat(RunRequests.awaitTheEnd(mvc, open)).as("the open run").containsEntry("state", "completed");

		CLOCK.set(Instant.parse(THIRD_TIME));
		Object next = admin.awaitTheRunAt(workflow, THIRD_TIME).get("run");

		admin.awaitTheNextTime(schedule, FOURTH_TIME);
		assertThat(admin.read(schedule)).containsEntry("skipped", skipped(1, SECOND_TIME, RUN_SKIPPED))
			.containsEntry("lastRun", lastRun(next, THIRD_TIME, "completed"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "runs.max-waiting", "runs.max-waiting-per-workflow" })
	void skippedHasTooManyWaitingAndCoreKeepsNoRunRecordWhenARunOfTheScheduleFillsTheRunQueue(String limit) {
		String workflow = admin.aWorkflowIn(BERLIN);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		RunRequests.holdTheTurns(mvc, jobMessages);
		SettingsRequests.set(mvc, limit, "1");
		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheNextTime(schedule, SECOND_TIME);

		CLOCK.set(Instant.parse(SECOND_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(1, SECOND_TIME, TOO_MANY_WAITING));

		admin.assertKeepsTheSkippedStarts(schedule, skipped(1, SECOND_TIME, TOO_MANY_WAITING));
		assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(FIRST_TIME);
	}

	@Test
	void skippedCountsBothReasonsTogetherAndShowsTheLastOneWhenTheyDiffer() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		RunRequests.holdTheTurns(mvc, jobMessages);
		SettingsRequests.set(mvc, "runs.max-waiting", "1");
		startDuringTheHold(admin.aWorkflowIn(BERLIN));

		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(1, FIRST_TIME, TOO_MANY_WAITING));
		SettingsRequests.set(mvc, "runs.max-waiting", "1000");
		startDuringTheHold(workflow);
		CLOCK.set(Instant.parse(SECOND_TIME));

		admin.awaitTheSkippedStarts(schedule, skipped(2, SECOND_TIME, RUN_SKIPPED));
	}

	/// The stored cron rule is `0 * * * * *`, and the schedule is on.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{"cron": "0 0 8 * * *"}                      | true
			{"enabled": false}                           | true
			{"name": "New name", "cron": "0 0 8 * * *"}  | true
			{"name": "New name"}                         | false
			{"cron": "0 * * * * *", "enabled": true}     | false
			""")
	void changeSetsTheCountTo0OnlyWhenItChangesTheCronRuleOrEnabled(String change, boolean to0) {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		String open = holdTheRunOfTheFirstTime(workflow, schedule);
		skipTheStartOfTheSecondTime(schedule);

		Map<String, @Nullable Object> changed = admin.change(schedule, change);

		assertThat(changed).as("the response of the change")
			.containsEntry("skipped", to0 ? noSkippedStart() : skipped(1, SECOND_TIME, RUN_SKIPPED))
			.containsEntry("lastRun", lastRun(open, FIRST_TIME, "waiting"))
			.isEqualTo(admin.read(schedule));
	}

	@Test
	void switchSetsTheCountTo0OnlyWhenItChangesEnabled() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		holdTheRunOfTheFirstTime(workflow, schedule);
		skipTheStartOfTheSecondTime(schedule);

		admin.switchTo(true, schedule);
		assertThat(admin.read(schedule)).as("the schedule that was on already")
			.containsEntry("skipped", skipped(1, SECOND_TIME, RUN_SKIPPED));
		admin.switchTo(false, schedule);
		assertThat(admin.read(schedule)).as("the schedule that is off").containsEntry("skipped", noSkippedStart());
		admin.switchTo(true, schedule);
		assertThat(admin.read(schedule)).as("the schedule that is on again")
			.containsEntry("skipped", noSkippedStart());

		CLOCK.set(Instant.parse(THIRD_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(1, THIRD_TIME, RUN_SKIPPED));
	}

	/// The move to a new owner switches the schedule off.
	@Test
	void deleteOfTheOwnerSetsTheCountTo0WhenTheWorkflowGetsANewOwner() {
		LoggedInUser owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		String workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), AdminSchedules.workflowBody(SKIP)));
		String schedule = ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each minute", EACH_MINUTE, true)));
		holdTheRunOfTheFirstTime(workflow, schedule);
		skipTheStartOfTheSecondTime(schedule);

		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), owner.userId()))
			.as("the delete of the owner").hasStatus(HttpStatus.NO_CONTENT);

		assertThat(admin.read(schedule)).containsEntry("enabled", false).containsEntry("skipped", noSkippedStart());
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', nullValues = "null", textBlock = """
			{"cron": "0 0 8 * * *"} | Each minute | 2030-01-02T07:00:00Z | true
			{"enabled": false}      | Each minute | null                 | true
			{"name": "New name"}    | New name    | 2030-01-02T02:03:00Z | false
			""")
	void theChangeOfAnOpenCeliumUserStaysWhenItComesBetweenTheRefusedStartAndItsCount(String change, String name,
			@Nullable String nextRunAt, boolean to0) {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		holdTheRunOfTheFirstTime(workflow, schedule);
		AtomicBoolean counted = doBeforeTheCount(() -> admin.change(schedule, change));

		CLOCK.set(Instant.parse(SECOND_TIME));
		await().atMost(LONGEST_WAIT).untilTrue(counted);

		admin.assertKeepsTheSkippedStarts(schedule, to0 ? noSkippedStart() : skipped(1, SECOND_TIME, RUN_SKIPPED));
		assertThat(admin.read(schedule)).containsEntry("name", name).containsEntry("nextRunAt", nextRunAt);
	}

	@Test
	void changeOfTheNameKeepsTheSkippedStartThatComesBetweenItsReadAndItsWrite() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		holdTheRunOfTheFirstTime(workflow, schedule);
		skipTheStartOfTheSecondTime(schedule);
		AtomicBoolean skippedInBetween = OtherWrite.afterExaminations(workflows, 2, () -> {
			CLOCK.set(Instant.parse(THIRD_TIME));
			admin.awaitTheSkippedStarts(schedule, skipped(2, THIRD_TIME, RUN_SKIPPED));
		}, workflow);

		admin.change(schedule, "{\"name\": \"New name\"}");

		assertThat(skippedInBetween).as("the skipped start came between the read and the write").isTrue();
		assertThat(admin.read(schedule)).containsEntry("name", "New name")
			.containsEntry("skipped", skipped(2, THIRD_TIME, RUN_SKIPPED))
			.containsEntry("nextRunAt", FOURTH_TIME);
	}

	/// The run stays in its turn, so it is open until the end of the test or of the hold. Gives its run ID.
	private String holdTheRunOfTheFirstTime(String workflow, String schedule) {
		jobMessages.hold();
		CLOCK.set(Instant.parse(FIRST_TIME));
		await().atMost(LONGEST_WAIT).until(() -> jobMessages.held() == 1);
		admin.awaitTheNextTime(schedule, SECOND_TIME);
		List<Map<String, Object>> runs = admin.runsOf(workflow);
		assertThat(runs).as("the runs of the workflow").hasSize(1);
		return (String) runs.getFirst().get("run");
	}

	private void skipTheStartOfTheSecondTime(String schedule) {
		CLOCK.set(Instant.parse(SECOND_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(1, SECOND_TIME, RUN_SKIPPED));
	}

	/// Only before the first count. It runs on another thread, because a request has no tenant task around it.
	private AtomicBoolean doBeforeTheCount(Runnable otherWrite) {
		AtomicBoolean first = new AtomicBoolean(true);
		AtomicBoolean counted = new AtomicBoolean();
		willAnswer(call -> {
			if (!first.getAndSet(false)) {
				return call.callRealMethod();
			}
			CompletableFuture.runAsync(otherWrite).join();
			Object result = call.callRealMethod();
			counted.set(true);
			return result;
		}).given(dueSchedules).countSkippedStart(any(), any(), any());
		return counted;
	}

	private void keepOnlyTheFieldsOfAnEarlierVersion(String schedule) {
		Document stored = mongo.getCollection("schedules").find(new Document("_id", schedule)).first();
		assertThat(stored).as("the stored schedule").isNotNull();
		stored.keySet().retainAll(FIELDS_OF_AN_EARLIER_VERSION);
		mongo.getCollection("schedules").replaceOne(new Document("_id", schedule), stored);
	}

	private void startDuringTheHold(String workflow) {
		RunRequests.startDuringAHold(mvc, jobMessages, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
