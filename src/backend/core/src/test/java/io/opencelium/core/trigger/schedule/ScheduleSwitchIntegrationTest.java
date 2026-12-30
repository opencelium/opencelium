package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
import io.opencelium.core.testsupport.OtherWrite;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleSwitchIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String SCHEDULES = "schedules";

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String EACH_MORNING = "0 0 8 * * *";

	private static final String NEXT_MORNING_IN_BERLIN = "2030-01-02T07:00:00Z";

	private static final String UNKNOWN_KEY = "7c20e1";

	private static final int LIMIT_BYTES = 65_536;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleSwitchIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@MockitoSpyBean
	WorkflowsForTriggers workflows;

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
	void switchListGivesNoNextTimeToEachScheduleOfTheListWhenAnEditorSwitches2Of3SchedulesOff() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String otherWorkflow = aWorkflowInBerlinOf(owner, "Sync orders");
		share(owner, workflow, editor, "edit");
		share(owner, otherWorkflow, editor, "edit");
		String first = aScheduleOf(owner, workflow, EACH_MORNING);
		String second = aScheduleOf(owner, otherWorkflow, EACH_MINUTE);
		String notInTheList = aScheduleOf(owner, workflow, EACH_MORNING);

		MvcTestResult response = switchList(editor, ScheduleRequests.switchBody(false, first, second));

		assertThat(response).as("the switch").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(read(editor, first)).containsEntry("enabled", false)
			.containsEntry("nextRunAt", null)
			.containsEntry("cron", EACH_MORNING);
		assertThat(read(editor, second)).containsEntry("enabled", false)
			.containsEntry("nextRunAt", null)
			.containsEntry("cron", EACH_MINUTE);
		assertThat(read(editor, notInTheList)).containsEntry("enabled", true)
			.containsEntry("nextRunAt", NEXT_MORNING_IN_BERLIN);
	}

	/// The rule for each minute has 5 missed times, and the changed time zone gives the other rule another next time.
	@Test
	void switchListGivesEachScheduleItsNextTimeAfterNowWhenTheSchedulesAreOnAgain() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String otherWorkflow = aWorkflowInBerlinOf(owner, "Sync orders");
		String eachMinute = aScheduleOf(owner, otherWorkflow, EACH_MINUTE);
		String eachMorning = aScheduleOf(owner, workflow, EACH_MORNING);
		assertThat(switchList(owner, ScheduleRequests.switchBody(false, eachMinute, eachMorning))).as("the switch-off")
			.hasStatus(HttpStatus.NO_CONTENT);
		moveToTashkent(owner, workflow);
		CLOCK.advance(Duration.ofMinutes(5));

		MvcTestResult response = switchList(owner, ScheduleRequests.switchBody(true, eachMinute, eachMorning));

		assertThat(response).as("the switch-on").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(read(owner, eachMinute)).containsEntry("enabled", true)
			.containsEntry("nextRunAt", "2030-01-02T02:06:00Z");
		assertThat(read(owner, eachMorning)).containsEntry("enabled", true)
			.containsEntry("nextRunAt", "2030-01-02T03:00:00Z");
	}

	/// The clock is after the next time of the schedule that stays on, so a new calculation would give another one.
	@Test
	void switchListKeepsTheNextTimeOfAScheduleThatIsOnWhenItSwitchesTheListOn() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String on = aScheduleOf(owner, workflow, EACH_MINUTE);
		String off = aScheduleOf(owner, workflow, EACH_MINUTE);
		assertThat(switchList(owner, ScheduleRequests.switchBody(false, off))).as("the switch-off")
			.hasStatus(HttpStatus.NO_CONTENT);
		CLOCK.advance(Duration.ofMinutes(5));

		MvcTestResult response = switchList(owner, ScheduleRequests.switchBody(true, on, off));

		assertThat(response).as("the switch-on").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(read(owner, on)).containsEntry("enabled", true).containsEntry("nextRunAt", "2030-01-02T02:01:00Z");
		assertThat(read(owner, off)).containsEntry("enabled", true).containsEntry("nextRunAt", "2030-01-02T02:06:00Z");
	}

	@ParameterizedTest(name = "after the examination {0}")
	@ValueSource(ints = { 1, 2 })
	void switchListGivesTheNextTimeOfTheChangedRuleWhenAnotherWriteChangesTheRuleOf1Schedule(int examinations) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String changed = aScheduleOf(owner, workflow, EACH_MINUTE);
		String other = aScheduleOf(owner, workflow, EACH_MINUTE);
		assertThat(switchList(owner, ScheduleRequests.switchBody(false, changed, other))).as("the switch-off")
			.hasStatus(HttpStatus.NO_CONTENT);
		AtomicBoolean otherWrite = OtherWrite.afterExaminations(workflows, examinations,
				() -> assertThat(mongo.getCollection(SCHEDULES)
					.updateOne(new Document("_id", changed), new Document("$set", new Document("cron", EACH_MORNING)))
					.getModifiedCount()).as("the changed schedules").isEqualTo(1L),
				workflow);

		MvcTestResult response = switchList(owner, ScheduleRequests.switchBody(true, changed, other));

		assertThat(response).as("the switch-on").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(otherWrite).as("the other write ran").isTrue();
		assertThat(read(owner, changed)).containsEntry("cron", EACH_MORNING)
			.containsEntry("enabled", true)
			.containsEntry("nextRunAt", NEXT_MORNING_IN_BERLIN);
		assertThat(read(owner, other)).containsEntry("cron", EACH_MINUTE)
			.containsEntry("enabled", true)
			.containsEntry("nextRunAt", "2030-01-02T02:01:00Z");
	}

	@Test
	void switchListSwitchesTheScheduleWhenTheBodyNamesItsKey2Times() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_MORNING);

		MvcTestResult response = switchList(owner, ScheduleRequests.switchBody(false, key, key));

		assertThat(response).as("the switch").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(read(owner, key)).containsEntry("enabled", false);
	}

	@Test
	void switchListGivesScheduleNotFoundThatNamesTheKeyAndChangesNothingWhen1KeyIsUnknown() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String first = aScheduleOf(owner, workflow, EACH_MORNING);
		String second = aScheduleOf(owner, workflow, EACH_MINUTE);
		List<Document> before = scheduleDocuments();

		MvcTestResult response = switchList(owner, ScheduleRequests.switchBody(false, first, UNKNOWN_KEY, second));

		ScheduleRequests.assertNamesTheKeys(response, HttpStatus.NOT_FOUND, "schedule-not-found", UNKNOWN_KEY);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// The incorrect `enabled` shows that the error of the keys comes before the error of a field.
	@ParameterizedTest(name = "enabled: {0}")
	@ValueSource(strings = { "false", "\"no\"" })
	void switchListGivesScheduleNotFoundThatNamesOnlyTheKeysWithoutAccessWhenAnotherKeyHasOnlyView(String enabled) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String withView = aWorkflowInBerlinOf(owner);
		share(owner, withView, sender, "view");
		String own = aScheduleOf(sender, aWorkflowInBerlinOf(sender), EACH_MORNING);
		String readable = aScheduleOf(owner, withView, EACH_MORNING);
		String hidden = aScheduleOf(owner, aWorkflowInBerlinOf(owner, "Sync orders"), EACH_MORNING);
		List<Document> before = scheduleDocuments();
		String body = "{\"keys\": [\"" + String.join("\", \"", own, readable, hidden, UNKNOWN_KEY)
				+ "\"], \"enabled\": " + enabled + "}";

		MvcTestResult response = switchList(sender, body);

		ScheduleRequests.assertNamesTheKeys(response, HttpStatus.NOT_FOUND, "schedule-not-found", hidden, UNKNOWN_KEY);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// The incorrect `enabled` shows that the error of the access comes before the error of a field.
	@ParameterizedTest(name = "enabled: {0}")
	@ValueSource(strings = { "false", "\"no\"" })
	void switchListGivesAccessDeniedThatNamesTheKeyAndChangesNothingWhen1KeyHasOnlyView(String enabled) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String withView = aWorkflowInBerlinOf(owner);
		share(owner, withView, sender, "view");
		String own = aScheduleOf(sender, aWorkflowInBerlinOf(sender), EACH_MORNING);
		String readable = aScheduleOf(owner, withView, EACH_MORNING);
		List<Document> before = scheduleDocuments();
		String body = "{\"keys\": [\"" + own + "\", \"" + readable + "\"], \"enabled\": " + enabled + "}";

		MvcTestResult response = switchList(sender, body);

		ScheduleRequests.assertNamesTheKeys(response, HttpStatus.FORBIDDEN, "access-denied", readable);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	/// Each body has the place `%1$s` for the key of a schedule of the sender.
	@ParameterizedTest(name = "{1}: {2}")
	@MethodSource("bodiesWithAnIncorrectField")
	void switchListGivesStatus400AndNamesTheFieldAndChangesNothingWhenAFieldIsIncorrect(String body, String field,
			String problem) {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_MORNING);
		List<Document> before = scheduleDocuments();

		MvcTestResult response = switchList(owner, body.formatted(key));

		ScheduleRequests.assertNamesOnly(response, field, problem);
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	static Stream<Arguments> bodiesWithAnIncorrectField() {
		String[] keys101 = Stream
			.concat(Stream.of("%1$s"), IntStream.rangeClosed(1, 100).mapToObj(number -> "key-" + number))
			.toArray(String[]::new);
		return Stream.of(arguments("{\"enabled\": false}", "keys", "missing-field"),
				arguments(ScheduleRequests.switchBody(false), "keys", "wrong-form"),
				arguments(ScheduleRequests.switchBody(false, keys101), "keys", "wrong-form"),
				arguments("{\"keys\": [\"%1$s\"]}", "enabled", "missing-field"),
				arguments("{\"keys\": [\"%1$s\"], \"enabled\": \"no\"}", "enabled", "wrong-type"),
				arguments("{\"keys\": [\"%1$s\"], \"enabled\": false, \"colour\": \"red\"}", "colour",
						"unknown-field"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "[]", "{\"enabled\": true, \"enabled\": false}" })
	void switchListGivesInvalidScheduleBodyWhenTheBodyIsNotExactly1JsonObject(String body) {
		MvcTestResult response = switchList(aMember(), body);

		LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, "invalid-schedule-body");
	}

	@Test
	void switchListGivesStatus413AndChangesNothingWhenTheBodyIsLargerThan64Kb() {
		LoggedInUser owner = aMember();
		String key = aScheduleOf(owner, aWorkflowInBerlinOf(owner), EACH_MORNING);
		String body = ScheduleRequests.switchBody(false, key);
		List<Document> before = scheduleDocuments();

		MvcTestResult response = switchList(owner, body + " ".repeat(LIMIT_BYTES + 1 - body.length()));

		LoginRequests.assertProblem(response, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(scheduleDocuments()).as("the stored schedules").isEqualTo(before);
	}

	private MvcTestResult switchList(LoggedInUser sender, String body) {
		return ScheduleRequests.switchList(mvc, sender.sessionJwt(), body);
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), key));
	}

	private List<Document> scheduleDocuments() {
		return mongo.getCollection(SCHEDULES).find().sort(new Document("_id", 1)).into(new ArrayList<>());
	}

	private String aScheduleOf(LoggedInUser owner, String workflow, String cron) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each day", cron, true)));
	}

	private String aWorkflowInBerlinOf(LoggedInUser owner) {
		return aWorkflowInBerlinOf(owner, "Sync tickets");
	}

	private String aWorkflowInBerlinOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withSettings("{ \"timeZone\": \"Europe/Berlin\" }")
			.put("name", name)
			.toString();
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
