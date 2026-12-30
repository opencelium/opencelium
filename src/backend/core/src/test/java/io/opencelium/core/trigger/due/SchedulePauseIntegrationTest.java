package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;

import static io.opencelium.core.testsupport.ScheduleRequests.setThePauseOfAllSchedules;
import static io.opencelium.core.testsupport.ScheduleRequests.skipped;
import static io.opencelium.core.trigger.due.AdminSchedules.awaitTheStoredNextTime;
import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class SchedulePauseIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String BERLIN = "Europe/Berlin";

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String FIRST_TIME = "2030-01-02T02:01:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:02:00Z";

	private static final String THIRD_TIME = "2030-01-02T02:03:00Z";

	private static final String FOURTH_TIME = "2030-01-02T02:04:00Z";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SchedulePauseIntegrationTest.class, () -> dataDir);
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

	@Autowired
	RecordedJobMessages jobMessages;

	private AdminSchedules admin;

	@BeforeEach
	void removeTheDataOfTheLastTestAndSetTheClock() {
		mongo.getCollection("schedules").deleteMany(new Document());
		StoredRuns.removeEachWithoutATurn(mongo);
		mongo.getCollection("tenant_settings").deleteMany(new Document());
		CLOCK.set(NOW);
		admin = new AdminSchedules(mvc, mongo);
	}

	@AfterEach
	void letTheHeldRunsGo() {
		jobMessages.reset();
	}

	@Test
	void onlyTheStartByHandGivesARunWhenAnAdminPausesTheSchedulesOfAllOpenCeliumUsers() {
		LoggedInUser member = aMember();
		String workflowOfTheMember = aWorkflowOf(member);
		String ofTheMember = aScheduleOf(member, workflowOfTheMember);
		String workflowOfTheAdmin = admin.aWorkflowIn(BERLIN);
		String ofTheAdmin = admin.aScheduleOf(workflowOfTheAdmin, "Each minute", EACH_MINUTE);
		setThePauseOfAllSchedules(mvc, true);

		CLOCK.set(Instant.parse(FIRST_TIME));
		List.of(ofTheMember, ofTheAdmin).forEach(schedule -> awaitTheStoredNextTime(mongo, schedule, SECOND_TIME));
		CLOCK.set(Instant.parse(SECOND_TIME));
		List.of(ofTheMember, ofTheAdmin).forEach(schedule -> awaitTheStoredNextTime(mongo, schedule, THIRD_TIME));
		assertThat(admin.runsOf(workflowOfTheMember)).as("the runs of the member during the pause").isEmpty();
		assertThat(admin.runsOf(workflowOfTheAdmin)).as("the runs of the admin during the pause").isEmpty();
		Map<String, Object> byHand = RunRequests.startAndAwaitTheEnd(mvc,
				LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflowOfTheAdmin);

		assertThat(byHand).as("the run by hand")
			.containsEntry("state", "completed")
			.extractingByKey("startedBy", InstanceOfAssertFactories.map(String.class, Object.class))
			.containsEntry("kind", "user");
		assertThat(admin.runsOf(workflowOfTheAdmin)).as("the runs after the start by hand").containsExactly(byHand);
	}

	@Test
	void skippedStaysAndTheOpenRunCompletesWhenATimeOfAScheduleComesDuringThePause() {
		String workflow = admin.aWorkflowWith("{ \"secondStart\": \"skip\", \"timeZone\": \"Europe/Berlin\" }");
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		jobMessages.hold();
		String open = RunRequests.startDuringAHold(mvc, jobMessages, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				workflow);
		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(1, FIRST_TIME, "run-skipped"));
		setThePauseOfAllSchedules(mvc, true);

		CLOCK.set(Instant.parse(SECOND_TIME));
		awaitTheStoredNextTime(mongo, schedule, THIRD_TIME);

		assertThat(admin.read(schedule)).containsEntry("skipped", skipped(1, FIRST_TIME, "run-skipped"));
		jobMessages.letGo();
		assertThat(RunRequests.awaitTheEnd(mvc, open)).as("the open run").containsEntry("state", "completed");
	}

	@Test
	void onlyTheScheduleThatIsOnStartsAndOnlyAtItsNextTimeWhenThePauseEndsAfterMissedTimes() {
		String workflow = admin.aWorkflowIn(BERLIN);
		String workflowOfTheOther = admin.aWorkflowIn(BERLIN);
		String on = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		String off = admin.aScheduleOf(workflowOfTheOther, "Each minute", EACH_MINUTE);
		admin.switchTo(false, off);
		setThePauseOfAllSchedules(mvc, true);
		CLOCK.set(Instant.parse("2030-01-02T02:03:30Z"));
		awaitTheStoredNextTime(mongo, on, FOURTH_TIME);

		setThePauseOfAllSchedules(mvc, false);

		admin.assertStayTheOnlyDueTimesOf(workflow);
		assertThat(admin.read(on)).as("the schedule that is on")
			.containsEntry("paused", false)
			.containsEntry("nextRunAt", FOURTH_TIME);
		assertThat(admin.read(off)).as("the schedule that is off")
			.containsEntry("enabled", false)
			.containsEntry("nextRunAt", null);
		CLOCK.set(Instant.parse(FOURTH_TIME));
		admin.awaitTheRunAt(workflow, FOURTH_TIME);
		assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(FOURTH_TIME);
		assertThat(admin.runsOf(workflowOfTheOther)).as("the runs of the schedule that is off").isEmpty();
	}

	@Test
	void theSchedulesWaitForTheEndOfThePauseWhenAnOpenCeliumUserMakesOrSwitchesThemOnDuringIt() {
		String workflowOfTheMade = admin.aWorkflowIn(BERLIN);
		String workflowOfTheSwitched = admin.aWorkflowIn(BERLIN);
		String switched = admin.aScheduleOf(workflowOfTheSwitched, "Each minute", EACH_MINUTE);
		admin.switchTo(false, switched);
		setThePauseOfAllSchedules(mvc, true);
		String made = admin.aScheduleOf(workflowOfTheMade, "Each minute", EACH_MINUTE);
		admin.switchTo(true, switched);

		CLOCK.set(Instant.parse(FIRST_TIME));
		List.of(made, switched).forEach(schedule -> awaitTheStoredNextTime(mongo, schedule, SECOND_TIME));
		setThePauseOfAllSchedules(mvc, false);
		CLOCK.set(Instant.parse(SECOND_TIME));

		assertThat(List.of(workflowOfTheMade, workflowOfTheSwitched)).allSatisfy(workflow -> {
			admin.awaitTheRunAt(workflow, SECOND_TIME);
			assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(SECOND_TIME);
		});
	}

	@Test
	void patchGivesStatus403AndKeepsThePauseWhenTheSenderIsNotTheTenantAdmin() {
		setThePauseOfAllSchedules(mvc, true);

		MvcTestResult change = SettingsRequests.change(mvc, aMember().sessionJwt(),
				SettingsRequests.changeBody(ScheduleRequests.PAUSE_SETTING, "false"));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc))).bodyJson()
			.extractingPath(SettingsRequests.valuePath(ScheduleRequests.PAUSE_SETTING))
			.isEqualTo(true);
	}

	private String aWorkflowOf(LoggedInUser owner) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				AdminSchedules.workflowBody("{ \"timeZone\": \"Europe/Berlin\" }")));
	}

	private String aScheduleOf(LoggedInUser owner, String workflow) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each minute", EACH_MINUTE, true)));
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
