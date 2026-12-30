package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleChangeIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String SCHEDULES = "schedules";

	private static final String NAME = "Each night";

	private static final String EACH_NIGHT = "0 30 2 * * *";

	private static final String NEXT_NIGHT_IN_BERLIN = "2030-01-03T01:30:00Z";

	private static final String EACH_MORNING = "0 0 8 * * *";

	private static final String NEXT_MORNING_IN_BERLIN = "2030-01-02T07:00:00Z";

	private static final String NEXT_MORNING_IN_TASHKENT = "2030-01-02T03:00:00Z";

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String TO_EACH_MORNING = "{\"cron\": \"" + EACH_MORNING + "\"}";

	private static final int LIMIT_BYTES = 65_536;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleChangeIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@MockitoSpyBean
	WorkflowsForTriggers workflows;

	@MockitoSpyBean
	RunService runs;

	/// Finds no schedule, so the timer changes nothing when a test moves the clock over a next time.
	@MockitoBean
	DueScheduleService dueSchedules;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void removeEachScheduleAndSetTheClock() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
		CLOCK.set(NOW);
	}

	@Test
	void changeFailsAndChangesNothingWhenTheDatabaseDoesNotGiveTheRuns() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT, true);
		Document before = mongo.getCollection(SCHEDULES).find(new Document("_id", key)).first();
		var failure = new DataAccessResourceFailureException("The database gives no answer.");
		willThrow(failure).given(runs).findRunsOf(any());

		MvcTestResult change = change(owner, key, TO_EACH_MORNING);

		assertThat(change).failure().rootCause().isSameAs(failure);
		assertThat(mongo.getCollection(SCHEDULES).find(new Document("_id", key)).first()).as("the stored schedule")
			.isEqualTo(before);
	}

	@Test
	void changeGivesTheReadFormWithTheNewNextTimeWhenAnEditorChangesTheCronRule() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		share(owner, workflow, editor, "edit");
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, true);

		MvcTestResult change = change(editor, key, TO_EACH_MORNING);

		assertThat(change).as("the change").hasStatusOk();
		Map<String, @Nullable Object> read = read(editor, key);
		assertThat(read).containsEntry("key", key)
			.containsEntry("cron", EACH_MORNING)
			.containsEntry("nextRunAt", NEXT_MORNING_IN_BERLIN)
			.containsEntry("name", NAME)
			.containsEntry("enabled", true)
			.containsEntry("access", "edit");
		assertThat(ScheduleRequests.fieldsOf(change)).as("the response of the change").isEqualTo(read);
	}

	@Test
	void changeCalculatesTheNextTimeInTheNewTimeZoneWhenTheCronRuleChangesAfterTheTimeZone() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, true);
		moveToTashkent(owner, workflow);

		MvcTestResult change = change(owner, key, TO_EACH_MORNING);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(owner, key)).containsEntry("timeZone", "Asia/Tashkent")
			.containsEntry("nextRunAt", NEXT_MORNING_IN_TASHKENT);
	}

	/// The changed time zone shows a new calculation: with it, the time would be another one.
	@Test
	void changeKeepsTheRuleAndTheNextTimeWhenTheBodyHasOnlyTheName() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, true);
		moveToTashkent(owner, workflow);

		MvcTestResult change = change(owner, key, "{\"name\": \"Sync of the night\"}");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(owner, key)).containsEntry("name", "Sync of the night")
			.containsEntry("cron", EACH_NIGHT)
			.containsEntry("enabled", true)
			.containsEntry("nextRunAt", NEXT_NIGHT_IN_BERLIN);
	}

	/// The start of a due schedule writes the next time too, also between the read and the write of a change.
	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void changeKeepsTheNextTimeOfAnotherWriteWhenTheBodyHasOnlyTheName(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, true);
		Date written = Date.from(Instant.parse("2030-01-04T01:30:00Z"));
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> setDirectly(key, new Document("nextRunAt", written)), workflow);

		MvcTestResult change = change(owner, key, "{\"name\": \"Sync of the night\"}");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(scheduleDocuments()).as("the stored schedules")
			.singleElement()
			.satisfies(stored -> assertThat(stored).containsEntry("name", "Sync of the night")
				.containsEntry("nextRunAt", written));
	}

	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void changeKeepsTheNewRuleAndNoNextTimeWhenAnotherWriteSwitchesTheScheduleOff(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, true);
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> setDirectly(key, new Document("enabled", false).append("nextRunAt", null)), workflow);

		MvcTestResult change = change(owner, key, TO_EACH_MORNING);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(scheduleDocuments()).as("the stored schedules").singleElement().satisfies(stored -> {
			assertThat(stored).containsEntry("cron", EACH_MORNING).containsEntry("enabled", false);
			assertThat(stored.get("nextRunAt")).as("nextRunAt").isNull();
		});
	}

	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void changeGivesTheNextTimeOfTheNewRuleWhenAnotherWriteSwitchesTheScheduleOn(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, false);
		Date nextNight = Date.from(Instant.parse(NEXT_NIGHT_IN_BERLIN));
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> setDirectly(key, new Document("enabled", true).append("nextRunAt", nextNight)), workflow);

		MvcTestResult change = change(owner, key, TO_EACH_MORNING);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(scheduleDocuments()).as("the stored schedules")
			.singleElement()
			.satisfies(stored -> assertThat(stored).containsEntry("cron", EACH_MORNING)
				.containsEntry("enabled", true)
				.containsEntry("nextRunAt", Date.from(Instant.parse(NEXT_MORNING_IN_BERLIN))));
	}

	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void changeGivesScheduleNotFoundAndKeepsNoScheduleWhenAnotherWriteDeletesTheSchedule(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, true);
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> assertThat(mongo.getCollection(SCHEDULES).deleteOne(new Document("_id", key)).getDeletedCount())
					.as("the deleted schedules").isEqualTo(1L),
				workflow);

		MvcTestResult change = change(owner, key, TO_EACH_MORNING);

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "schedule-not-found");
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(scheduleDocuments()).as("the stored schedules").isEmpty();
	}

	/// The clock is after the next time, so a new calculation would give another one.
	@Test
	void changeKeepsTheNextTimeWhenTheCronRuleAndEnabledHaveTheStoredValues() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_MINUTE, true);
		CLOCK.advance(Duration.ofMinutes(5));
		String body = "{\"name\": \"Each minute\", \"cron\": \"" + EACH_MINUTE + "\", \"enabled\": true}";

		MvcTestResult change = change(owner, key, body);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(owner, key)).containsEntry("name", "Each minute")
			.containsEntry("cron", EACH_MINUTE)
			.containsEntry("enabled", true)
			.containsEntry("nextRunAt", "2030-01-02T02:01:00Z");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{}", "{\"name\": null}", "{\"cron\": null}", "{\"enabled\": null}",
			"{\"name\": null, \"cron\": null, \"enabled\": null}" })
	void changeGivesTheReadFormAndChangesNothingWhenTheBodyHasNoValue(String body) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_MINUTE, true);
		List<Document> before = scheduleDocuments();
		CLOCK.advance(Duration.ofMinutes(5));

		MvcTestResult change = change(owner, key, body);

		assertThat(ScheduleRequests.fieldsOf(change)).as("the response of the change").isEqualTo(read(owner, key));
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	@Test
	void changeGivesNoNextTimeWhenItSwitchesTheScheduleOff() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT, true);

		MvcTestResult change = change(owner, key, "{\"enabled\": false}");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(owner, key)).containsEntry("enabled", false)
			.containsEntry("nextRunAt", null)
			.containsEntry("name", NAME)
			.containsEntry("cron", EACH_NIGHT);
	}

	@Test
	void changeGivesTheNextTimeAfterNowWhenItSwitchesTheScheduleOnAfterMissedTimes() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_MINUTE, true);
		assertThat(change(owner, key, "{\"enabled\": false}")).as("the switch-off").hasStatusOk();
		CLOCK.advance(Duration.ofMinutes(5));

		MvcTestResult change = change(owner, key, "{\"enabled\": true}");

		assertThat(change).as("the switch-on").hasStatusOk();
		assertThat(read(owner, key)).containsEntry("enabled", true).containsEntry("nextRunAt", "2030-01-02T02:06:00Z");
	}

	/// February 29 is a Sunday in 2032, and then not before 2060. The session JWT of the owner expires before the change,
	/// so another OpenCelium user logs in.
	@Test
	void changeGivesNoNextTimeWhenTheStoredRuleHasNoTimeInTheNext10YearsAnyMore() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareWithEveryoneBody("edit")))
			.as("the share of the workflow").hasStatusOk();
		String key = aScheduleOf(owner, workflow, "0 0 8 29 2 SUN", false);
		CLOCK.set(Instant.parse("2032-03-01T00:00:00Z"));
		LoggedInUser editor = aMember();

		MvcTestResult change = change(editor, key, "{\"enabled\": true}");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(editor, key)).containsEntry("enabled", true).containsEntry("nextRunAt", null);
	}

	@Test
	void changeGivesNoNextTimeWhenTheCronRuleOfAScheduleThatIsOffChanges() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT, false);

		MvcTestResult change = change(owner, key, TO_EACH_MORNING);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(owner, key)).containsEntry("cron", EACH_MORNING)
			.containsEntry("enabled", false)
			.containsEntry("nextRunAt", null);
	}

	@Test
	void changeChangesEachFieldWhenTheBodyHasTheNameAndTheCronRuleAndEnabled() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT, false);
		String body = "{\"name\": \"Each morning\", \"cron\": \"" + EACH_MORNING + "\", \"enabled\": true}";

		MvcTestResult change = change(owner, key, body);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(read(owner, key)).containsEntry("name", "Each morning")
			.containsEntry("cron", EACH_MORNING)
			.containsEntry("enabled", true)
			.containsEntry("nextRunAt", NEXT_MORNING_IN_BERLIN);
	}

	@ParameterizedTest(name = "{0}, enabled: {1}")
	@CsvSource({ "0 30 2 * *, true", "0 0 8 30 2 *, true", "0 30 2 * *, false" })
	void changeGivesStatus400AndNamesCronAndChangesNothingWhenTheRuleIsIncorrect(String cron, boolean enabled) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT, enabled);
		List<Document> before = scheduleDocuments();

		MvcTestResult change = change(owner, key, "{\"name\": \"Each morning\", \"cron\": \"" + cron + "\"}");

		ScheduleRequests.assertNamesOnly(change, "cron", "wrong-form");
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			"cron": "0 0 8 * * *", "name": ""              | name     | wrong-form
			"cron": "0 0 8 * * *", "enabled": "yes"        | enabled  | wrong-type
			"cron": "0 0 8 * * *", "workflow": "4d1e90"    | workflow | unknown-field
			"cron": "0 0 8 * * *", "colour": "red"         | colour   | unknown-field
			"cron": 5                                      | cron     | wrong-type
			""")
	void changeGivesStatus400AndNamesTheFieldAndChangesNothingWhenAFieldIsIncorrect(String fields, String field,
			String problem) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT, true);
		List<Document> before = scheduleDocuments();

		MvcTestResult change = change(owner, key, "{" + fields + "}");

		ScheduleRequests.assertNamesOnly(change, field, problem);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// The workflow key of the schedule itself is no exception.
	@Test
	void changeNamesEachIncorrectFieldWhenTheBodyHasMoreThan1() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, true);
		String body = ScheduleRequests.makeBody(workflow, "", "0 30 2 * *", true);

		MvcTestResult change = change(owner, key, body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-schedule");
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(change), "$.errors[*].field")).as("errors")
			.containsExactlyInAnyOrder("workflow", "name", "cron");
	}

	/// No schedule has the key: the form of the body comes before the key.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "[]", "{\"name\": \"Each night\", \"name\": \"Each day\"}" })
	void changeGivesInvalidScheduleBodyWhenTheBodyIsNotExactly1JsonObject(String body) {
		MvcTestResult change = change(aMember(), "7c20e1", body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-schedule-body");
	}

	@Test
	void changeGivesStatus413OnlyWhenTheBodyIsLargerThan64Kb() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT, true);
		String largest = TO_EACH_MORNING + " ".repeat(LIMIT_BYTES - TO_EACH_MORNING.length());

		MvcTestResult ofALarger = change(owner, key, largest + " ");
		Map<String, @Nullable Object> afterTheLarger = read(owner, key);
		MvcTestResult ofTheLargest = change(owner, key, largest);

		LoginRequests.assertProblem(ofALarger, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(afterTheLarger).as("the read after the larger body").containsEntry("cron", EACH_NIGHT);
		assertThat(ofTheLargest).as("a body of 64 KB").hasStatusOk();
	}

	/// The key comes before the rule, so an incorrect rule gives the same response.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { EACH_NIGHT, "0 30 2 * *" })
	void changeGivesScheduleNotFoundWhenNoScheduleHasTheKey(String cron) {
		MvcTestResult change = change(aMember(), "7c20e1", "{\"cron\": \"" + cron + "\"}");

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, "schedule-not-found");
	}

	@Test
	void changeGivesAccessDeniedAndNotTheErrorOfTheRuleWhenTheSenderHasOnlyView() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		share(owner, workflow, reader, "view");
		String key = aScheduleOf(owner, workflow, EACH_NIGHT, true);

		MvcTestResult change = change(reader, key, "{\"cron\": \"0 30 2 * *\"}");

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
	}

	private MvcTestResult change(LoggedInUser sender, String key, String body) {
		return ScheduleRequests.change(mvc, sender.sessionJwt(), key, body);
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), key));
	}

	private void setDirectly(String key, Document fields) {
		assertThat(mongo.getCollection(SCHEDULES)
			.updateOne(new Document("_id", key), new Document("$set", fields))
			.getModifiedCount()).as("the schedules that the other write changed").isEqualTo(1L);
	}

	private List<Document> scheduleDocuments() {
		return mongo.getCollection(SCHEDULES).find().into(new ArrayList<>());
	}

	private String aScheduleOf(LoggedInUser owner, String workflow, String cron, boolean enabled) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, NAME, cron, enabled)));
	}

	private String aWorkflowInBerlinOf(LoggedInUser owner) {
		String workflow = WorkflowFixture.withSettings("{ \"timeZone\": \"Europe/Berlin\" }").toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void moveToTashkent(LoggedInUser owner, String workflow) {
		String changed = WorkflowFixture.withSettings("{ \"timeZone\": \"Asia/Tashkent\" }").toString();
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), workflow, "\"1\"", changed))
			.as("the change of the workflow").hasStatusOk();
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser user, String level) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
