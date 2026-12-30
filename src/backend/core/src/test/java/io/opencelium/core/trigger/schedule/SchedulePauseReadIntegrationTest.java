package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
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

import static io.opencelium.core.testsupport.ScheduleRequests.setThePauseOfAllSchedules;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@MongoIntegrationTest
@AutoConfigureMockMvc
class SchedulePauseReadIntegrationTest {

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final String EACH_NIGHT = "0 30 2 * * *";

	private static final String NEXT_NIGHT_IN_BERLIN = "2030-01-03T01:30:00Z";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SchedulePauseReadIntegrationTest.class, () -> dataDir);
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
	void removeTheSchedulesAndThePauseOfTheLastTest() {
		mongo.getCollection("schedules").deleteMany(new Document());
		mongo.getCollection("tenant_settings").deleteMany(new Document());
	}

	@Test
	void readAndEachListShowThePauseAndNoNextTimeUntilTheEndOfThePauseWhenTheReaderHasOnlyView() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view"))).as("the share")
			.hasStatusOk();
		String on = ScheduleRequests.keyOf(make(owner, workflow, true));
		String off = ScheduleRequests.keyOf(make(owner, workflow, false));
		Map<String, @Nullable Object> onBefore = read(reader, on);
		Map<String, @Nullable Object> offBefore = read(reader, off);
		assertThat(onBefore).as("the schedule before the pause")
			.containsEntry("paused", false)
			.containsEntry("enabled", true)
			.containsEntry("nextRunAt", NEXT_NIGHT_IN_BERLIN);

		setThePauseOfAllSchedules(mvc, true);

		assertThat(read(reader, on)).as("the schedule that is on").isEqualTo(pausedFormOf(onBefore));
		assertThat(read(reader, off)).as("the schedule that is off").isEqualTo(pausedFormOf(offBefore));
		assertThat(eachListOf(reader, workflow)).allSatisfy(list -> assertThat(list)
			.containsExactlyInAnyOrder(pausedFormOf(onBefore), pausedFormOf(offBefore)));
		assertThat(listOfAllSchedules()).as("the list of a tenant admin")
			.extracting(entry -> entry.get("key"), entry -> entry.get("enabled"), entry -> entry.get("nextRunAt"),
					entry -> entry.get("paused"))
			.containsExactlyInAnyOrder(tuple(on, true, null, true), tuple(off, false, null, true));

		setThePauseOfAllSchedules(mvc, false);

		assertThat(read(reader, on)).as("the schedule that is on, after the pause").isEqualTo(onBefore);
		assertThat(read(reader, off)).as("the schedule that is off, after the pause").isEqualTo(offBefore);
		assertThat(eachListOf(reader, workflow))
			.allSatisfy(list -> assertThat(list).containsExactlyInAnyOrder(onBefore, offBefore));
	}

	@Test
	void makeShowsThePauseAndTheReadShowsTheNextTimeAfterItWhenTheMakeComesDuringThePause() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		setThePauseOfAllSchedules(mvc, true);

		MvcTestResult make = make(owner, workflow, true);

		String key = ScheduleRequests.keyOf(make);
		assertThat(WorkflowRequests.fieldsOf(make)).as("the response of the make")
			.containsEntry("paused", true)
			.containsEntry("enabled", true)
			.containsEntry("nextRunAt", null)
			.isEqualTo(read(owner, key));
		setThePauseOfAllSchedules(mvc, false);
		assertThat(read(owner, key)).as("the schedule after the pause")
			.containsEntry("paused", false)
			.containsEntry("nextRunAt", NEXT_NIGHT_IN_BERLIN);
	}

	/// A change of only the name must not write the hidden next time into the database.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', nullValues = "null", textBlock = """
			{"name": "New name"}    | true  | 2030-01-03T01:30:00Z
			{"cron": "0 0 8 * * *"} | true  | 2030-01-02T07:00:00Z
			{"enabled": false}      | false | null
			""")
	void changeShowsThePauseAndTheReadShowsTheNextTimeAfterItWhenTheChangeComesDuringThePause(String body,
			boolean enabled, @Nullable String nextRunAt) {
		LoggedInUser owner = aMember();
		String key = ScheduleRequests.keyOf(make(owner, aWorkflowInBerlinOf(owner), true));
		setThePauseOfAllSchedules(mvc, true);

		Map<String, @Nullable Object> changed = ScheduleRequests
			.fieldsOf(ScheduleRequests.change(mvc, owner.sessionJwt(), key, body));

		assertThat(changed).as("the response of the change")
			.containsEntry("paused", true)
			.containsEntry("enabled", enabled)
			.containsEntry("nextRunAt", null)
			.isEqualTo(read(owner, key));
		setThePauseOfAllSchedules(mvc, false);
		assertThat(read(owner, key)).as("the schedule after the pause")
			.containsEntry("paused", false)
			.containsEntry("enabled", enabled)
			.containsEntry("nextRunAt", nextRunAt);
	}

	@Test
	void previewGivesTheNextTimesAsUsualWhenTheSchedulesArePaused() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowInBerlinOf(owner);
		setThePauseOfAllSchedules(mvc, true);

		MvcTestResult preview = ScheduleRequests.preview(mvc, owner.sessionJwt(),
				ScheduleRequests.previewBody(workflow, EACH_NIGHT));

		assertThat(ScheduleRequests.timesOf(preview)).as("the times of the preview")
			.containsExactly(Instant.parse("2030-01-03T01:30:00Z"), Instant.parse("2030-01-04T01:30:00Z"),
					Instant.parse("2030-01-05T01:30:00Z"), Instant.parse("2030-01-06T01:30:00Z"),
					Instant.parse("2030-01-07T01:30:00Z"));
	}

	private static Map<String, @Nullable Object> pausedFormOf(Map<String, @Nullable Object> schedule) {
		Map<String, @Nullable Object> paused = new LinkedHashMap<>(schedule);
		paused.put("paused", true);
		paused.put("nextRunAt", null);
		return paused;
	}

	private List<List<Map<String, @Nullable Object>>> eachListOf(LoggedInUser reader, String workflow) {
		return List.of(ScheduleRequests.entriesOf(ScheduleRequests.list(mvc, reader.sessionJwt())),
				ScheduleRequests.entriesOf(ScheduleRequests.listWithQuery(mvc, reader.sessionJwt(),
						ScheduleRequests.workflowQuery(workflow))));
	}

	private List<Map<String, @Nullable Object>> listOfAllSchedules() {
		return ScheduleRequests.entriesOf(ScheduleRequests.listWithQuery(mvc,
				LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), ScheduleRequests.ALL_QUERY));
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), key));
	}

	private MvcTestResult make(LoggedInUser owner, String workflow, boolean enabled) {
		return ScheduleRequests.make(mvc, owner.sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Each night", EACH_NIGHT, enabled));
	}

	private String aWorkflowInBerlinOf(LoggedInUser owner) {
		String workflow = WorkflowFixture.withSettings("{ \"timeZone\": \"Europe/Berlin\" }").toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
