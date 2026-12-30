package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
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
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.mongodb.core.query.Update.update;

@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ScheduleMakeIntegrationTest {

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final String SCHEDULES = "schedules";

	private static final String NAME = "Each night";

	private static final String EACH_NIGHT = "0 30 2 * * *";

	private static final String NEXT_NIGHT_IN_BERLIN = "2030-01-03T01:30:00Z";

	private static final int LIMIT_BYTES = 65_536;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleMakeIntegrationTest.class, () -> dataDir);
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

	@BeforeEach
	void removeEachSchedule() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
	}

	@Test
	void makeGivesStatus201AndTheReadShowsTheNextTimeWhenTheScheduleIsOn() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);

		MvcTestResult make = make(owner, workflow, EACH_NIGHT, true);

		String key = ScheduleRequests.keyOf(make);
		Map<String, @Nullable Object> read = read(owner, key);
		assertThat(read)
			.containsOnlyKeys("key", "workflow", "name", "cron", "timeZone", "enabled", "nextRunAt", "paused",
					"lastRun", "failedInSequence", "skipped", "access")
			.containsEntry("key", key)
			.containsEntry("workflow", Map.of("key", workflow, "name", "Sync tickets"))
			.containsEntry("name", NAME)
			.containsEntry("cron", EACH_NIGHT)
			.containsEntry("timeZone", "Europe/Berlin")
			.containsEntry("enabled", true)
			.containsEntry("nextRunAt", NEXT_NIGHT_IN_BERLIN)
			.containsEntry("paused", false)
			.containsEntry("lastRun", null)
			.containsEntry("failedInSequence", 0)
			.containsEntry("skipped", ScheduleRequests.noSkippedStart())
			.containsEntry("access", "admin");
		assertThat(WorkflowRequests.fieldsOf(make)).as("the response of the make").isEqualTo(read);
		assertThat(mongo.getCollection(SCHEDULES).find()).as("the stored schedules")
			.singleElement()
			.satisfies(stored -> assertThat(stored).containsEntry("tenantId", "self-host-tenant"));
	}

	@Test
	void makeGivesNoNextTimeWhenTheScheduleIsOff() {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, aWorkflowInBerlinOf(owner), EACH_NIGHT, false);

		assertThat(read(owner, ScheduleRequests.keyOf(make))).containsEntry("enabled", false)
			.containsEntry("nextRunAt", null);
	}

	@Test
	void makeSwitchesTheScheduleOnWhenTheBodyHasNoEnabled() {
		LoggedInUser owner = aMember();
		String body = "{\"workflow\": \"" + aWorkflowInBerlinOf(owner) + "\", \"name\": \"" + NAME + "\", \"cron\": \""
				+ EACH_NIGHT + "\"}";

		MvcTestResult make = ScheduleRequests.make(mvc, owner.sessionJwt(), body);

		assertThat(read(owner, ScheduleRequests.keyOf(make))).containsEntry("enabled", true)
			.containsEntry("nextRunAt", NEXT_NIGHT_IN_BERLIN);
	}

	@Test
	void makeKeepsEachScheduleWhen2SchedulesOfAWorkflowHaveTheSameName() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);

		String first = ScheduleRequests.keyOf(make(owner, workflow, EACH_NIGHT, true));
		String second = ScheduleRequests.keyOf(make(owner, workflow, "0 0 8 * * *", true));

		assertThat(second).as("the second schedule key").isNotEqualTo(first);
		assertThat(read(owner, first)).containsEntry("name", NAME).containsEntry("cron", EACH_NIGHT);
		assertThat(read(owner, second)).containsEntry("name", NAME).containsEntry("cron", "0 0 8 * * *");
	}

	@Test
	void readGivesTheNewNameAndTimeZoneOfTheWorkflowAndKeepsTheNextTimeWhenTheWorkflowChanges() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String key = ScheduleRequests.keyOf(make(owner, workflow, EACH_NIGHT, true));
		String changed = WorkflowFixture.withSettings("{ \"timeZone\": \"Asia/Tashkent\" }")
			.put("name", "Sync orders")
			.toString();
		assertThat(WorkflowRequests.change(mvc, owner.sessionJwt(), workflow, "\"1\"", changed))
			.as("the change of the workflow").hasStatusOk();

		Map<String, @Nullable Object> read = read(owner, key);

		assertThat(read).containsEntry("workflow", Map.of("key", workflow, "name", "Sync orders"))
			.containsEntry("timeZone", "Asia/Tashkent")
			.containsEntry("nextRunAt", NEXT_NIGHT_IN_BERLIN);
	}

	@ParameterizedTest(name = "{0}, enabled: {1}")
	@CsvSource({ "0 30 2 * *, true", "0 0 8 30 2 *, true", "0 30 2 * * * 2030, true", "@daily, true",
			"0 30 2 * *, false" })
	void makeGivesStatus400AndNamesCronWhenTheRuleIsIncorrect(String cron, boolean enabled) {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, aWorkflowInBerlinOf(owner), cron, enabled);

		ScheduleRequests.assertNamesOnly(make, "cron", "wrong-form");
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			"name": "Each night", "enabled": "yes"                  | enabled | wrong-type
			"name": "Each night", "enabled": true, "colour": "red"  | colour  | unknown-field
			"enabled": true                                         | name    | missing-field
			""")
	void makeGivesStatus400AndNamesTheFieldWhenAFieldIsIncorrect(String fields, String field, String problem) {
		LoggedInUser owner = aMember();
		String body = "{\"workflow\": \"" + aWorkflowInBerlinOf(owner) + "\", \"cron\": \"" + EACH_NIGHT + "\", "
				+ fields + "}";

		MvcTestResult make = ScheduleRequests.make(mvc, owner.sessionJwt(), body);

		ScheduleRequests.assertNamesOnly(make, field, problem);
		assertThat(storedSchedules()).as("the stored schedules").isZero();
	}

	@Test
	void makeGivesStatus400AndNamesWorkflowWhenTheBodyHasNoWorkflowKey() {
		String body = "{\"name\": \"" + NAME + "\", \"cron\": \"" + EACH_NIGHT + "\"}";

		MvcTestResult make = ScheduleRequests.make(mvc, aMember().sessionJwt(), body);

		ScheduleRequests.assertNamesOnly(make, "workflow", "missing-field");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "[]", "{\"name\": \"Each night\", \"name\": \"Each day\"}" })
	void makeGivesInvalidScheduleBodyWhenTheBodyIsNotExactly1JsonObject(String body) {
		MvcTestResult make = ScheduleRequests.make(mvc, aMember().sessionJwt(), body);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, "invalid-schedule-body");
	}

	@Test
	void makeGivesStatus413OnlyWhenTheBodyIsLargerThan64Kb() {
		LoggedInUser owner = aMember();
		String body = ScheduleRequests.makeBody(aWorkflowInBerlinOf(owner), NAME, EACH_NIGHT, true);
		String largest = body + " ".repeat(LIMIT_BYTES - body.length());

		MvcTestResult ofTheLargest = ScheduleRequests.make(mvc, owner.sessionJwt(), largest);
		MvcTestResult ofALarger = ScheduleRequests.make(mvc, owner.sessionJwt(), largest + " ");

		assertThat(ofTheLargest).as("a body of 64 KB").hasStatus(HttpStatus.CREATED);
		LoginRequests.assertProblem(ofALarger, HttpStatus.CONTENT_TOO_LARGE, "body-too-large");
		assertThat(storedSchedules()).as("the stored schedules").isEqualTo(1L);
	}

	@Test
	void makeWrites1LogLineWithTheKeysAndTheUsernameOfTheSenderWhenAnEditorMakesTheSchedule(CapturedOutput output) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		String share = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit");
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, share)).as("the share").hasStatusOk();

		String key = ScheduleRequests.keyOf(make(editor, workflow, EACH_NIGHT, true));

		List<String> lines = output.getAll().lines().filter(line -> line.contains(key)).toList();
		assertThat(lines).as("the log lines with the schedule key")
			.singleElement()
			.asString()
			.contains(" INFO ", workflow, LoginRequests.usernameOf(mongo, editor));
	}

	/// Core refuses such a username, but an IdP or a directory can also give one.
	@Test
	void makeKeepsTheLogLineAs1LineWhenTheUsernameHasALineFeed(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		mongo.updateFirst(query(where("id").is(owner.userId())), update("username", "eve\nforged"), UserDocument.class);

		String key = ScheduleRequests.keyOf(make(owner, workflow, EACH_NIGHT, true));

		assertThat(output.getAll().lines().filter(line -> line.contains(key))).as("the log lines with the schedule key")
			.singleElement()
			.asString()
			.contains("eve", "forged");
	}

	private MvcTestResult make(LoggedInUser sender, String workflow, String cron, boolean enabled) {
		return ScheduleRequests.make(mvc, sender.sessionJwt(),
				ScheduleRequests.makeBody(workflow, NAME, cron, enabled));
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), key));
	}

	private long storedSchedules() {
		return mongo.getCollection(SCHEDULES).countDocuments();
	}

	private String aWorkflowInBerlinOf(LoggedInUser owner) {
		String workflow = WorkflowFixture.withSettings("{ \"timeZone\": \"Europe/Berlin\" }").toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
