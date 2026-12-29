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
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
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
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleListIntegrationTest {

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final String SCHEDULES = "schedules";

	private static final String EACH_NIGHT = "0 30 2 * * *";

	private static final String WORKFLOW_NOT_FOUND = "workflow-not-found";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleListIntegrationTest.class, () -> dataDir);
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
	void listGivesTheReadFormOfEachScheduleWhenTheSenderOwnsAWorkflowAndHasEditOnAnother() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		String own = aWorkflowOf(editor, "Close tickets");
		String shared = aWorkflowOf(owner, "Sync tickets");
		share(owner, shared, InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "edit"));
		String on = make(editor, shared, "Each night", true);
		String off = make(editor, own, "Each night", false);

		List<Map<String, @Nullable Object>> list = listOf(editor);

		assertThat(list).as("the list").containsExactly(read(editor, off), read(editor, on));
		assertThat(list.getFirst()).containsEntry("nextRunAt", null).containsEntry("access", "admin");
		assertThat(list.getLast()).containsEntry("nextRunAt", "2030-01-03T01:30:00Z").containsEntry("access", "edit");
	}

	@Test
	void listShowsTheTimeZoneOfTheTenantOnlyWhenTheWorkflowHasNoChoice() {
		SettingsRequests.set(mvc, "workflows.time-zone", "\"Asia/Tashkent\"");
		LoggedInUser owner = aMember();
		make(owner, aWorkflowOf(owner, "Close tickets"), "Each night", true);
		make(owner, aWorkflowOf(owner, "Sync tickets", "{}"), "Each night", true);

		assertThat(listOf(owner)).as("the list")
			.extracting(entry -> entry.get("timeZone"), entry -> entry.get("nextRunAt"))
			.containsExactly(tuple("Europe/Berlin", "2030-01-03T01:30:00Z"),
					tuple("Asia/Tashkent", "2030-01-02T21:30:00Z"));
	}

	@ParameterizedTest(name = "for everyone: {0}")
	@ValueSource(booleans = { false, true })
	void listGivesOnlyTheSchedulesOfTheSharedWorkflowWhenTheSenderHasNoRoleAndOnlyView(boolean everyone) {
		LoggedInUser owner = aMember();
		LoggedInUser reader = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String shared = aWorkflowOf(owner, "Sync tickets");
		share(owner, shared, everyone ? InvokerRequests.shareWithEveryoneBody("view")
				: InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view"));
		String day = make(owner, shared, "Each day", true);
		String night = make(owner, shared, "Each night", true);
		make(owner, aWorkflowOf(owner, "Close tickets"), "Each night", true);

		List<Map<String, @Nullable Object>> list = listOf(reader);

		assertThat(list).as("the list").containsExactly(read(reader, day), read(reader, night));
		assertThat(list).extracting(entry -> entry.get("access")).containsOnly("view");
	}

	@Test
	void listGivesAnEmptyArrayWhenTheSenderHasNoAccessToAWorkflow() {
		LoggedInUser owner = aMember();
		make(owner, aWorkflowOf(owner, "Sync tickets"), "Each night", true);

		assertThat(listOf(aMember())).as("the list").isEmpty();
	}

	@Test
	void listShowsNoNewScheduleWhenTheSenderReadsAPreview() {
		LoggedInUser owner = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		String made = make(owner, workflow, "Each night", true);
		MvcTestResult preview = ScheduleRequests.preview(mvc, owner.sessionJwt(),
				ScheduleRequests.previewBody(workflow, EACH_NIGHT));
		assertThat(ScheduleRequests.timesOf(preview)).as("the times of the preview").hasSize(5);

		assertThat(keysOf(listOf(owner))).as("the schedule keys").containsExactly(made);
	}

	/// A schedule key of a make is random, so the test gives the 2 schedules with 1 name their keys.
	@Test
	void listOrdersByWorkflowNameThenScheduleNameThenScheduleKeyWhenTheNamesDifferInCase() {
		LoggedInUser reader = aMember();
		LoggedInUser other = aMember();
		String sync = aWorkflowOf(reader, "Sync tickets");
		String syncOfTheOther = aWorkflowOf(other, "sync tickets");
		share(other, syncOfTheOther, InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view"));
		setKey(make(reader, sync, "Charlie", true), "7c20e2");
		String alpha = make(reader, sync, "Alpha", true);
		setKey(make(other, syncOfTheOther, "Charlie", true), "7c20e1");
		String bravo = make(other, syncOfTheOther, "bravo", true);
		String delta = make(reader, aWorkflowOf(reader, "Close tickets"), "Delta", true);

		assertThat(keysOf(listOf(reader))).as("the schedule keys")
			.containsExactly(delta, alpha, bravo, "7c20e1", "7c20e2");
	}

	@Test
	void listWithAWorkflowKeyGivesOnlyTheSchedulesOfTheWorkflowWhenTheSenderHasView() {
		LoggedInUser owner = aMember();
		LoggedInUser reader = aMember();
		String sync = aWorkflowOf(owner, "Sync tickets");
		String close = aWorkflowOf(owner, "Close tickets");
		String withoutASchedule = aWorkflowOf(owner, "Move tickets");
		for (String workflow : List.of(sync, close, withoutASchedule)) {
			share(owner, workflow, InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, reader), "view"));
		}
		String night = make(owner, sync, "Each night", true);
		String day = make(owner, sync, "Each day", true);
		make(owner, close, "Each night", true);

		MvcTestResult ofSync = listOfTheWorkflow(reader, sync);
		MvcTestResult ofTheOther = listOfTheWorkflow(reader, withoutASchedule);

		assertThat(ScheduleRequests.entriesOf(ofSync)).as("the schedules of the workflow")
			.containsExactly(read(reader, day), read(reader, night));
		assertThat(ScheduleRequests.entriesOf(ofTheOther)).as("the schedules of the workflow without one").isEmpty();
	}

	@Test
	void listWithAWorkflowKeyGivesTheResponseOfAnUnknownKeyWhenTheSenderHasNoAccess() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = aWorkflowOf(owner, "Sync tickets");
		make(owner, workflow, "Each night", true);

		MvcTestResult withoutAccess = listOfTheWorkflow(other, workflow);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(WorkflowRequests.delete(mvc, owner.sessionJwt(), workflow)).as("the delete of the workflow")
			.hasStatus(HttpStatus.NO_CONTENT);
		MvcTestResult ofAnUnknownKey = listOfTheWorkflow(other, workflow);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	private List<Map<String, @Nullable Object>> listOf(LoggedInUser reader) {
		return ScheduleRequests.entriesOf(ScheduleRequests.list(mvc, reader.sessionJwt()));
	}

	private MvcTestResult listOfTheWorkflow(LoggedInUser reader, String workflow) {
		return ScheduleRequests.listWithQuery(mvc, reader.sessionJwt(), ScheduleRequests.workflowQuery(workflow));
	}

	private static List<@Nullable Object> keysOf(List<Map<String, @Nullable Object>> list) {
		return list.stream().map(entry -> entry.get("key")).toList();
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), key));
	}

	private String make(LoggedInUser sender, String workflow, String name, boolean enabled) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, sender.sessionJwt(),
				ScheduleRequests.makeBody(workflow, name, EACH_NIGHT, enabled)));
	}

	private void setKey(String key, String newKey) {
		Document stored = mongo.getCollection(SCHEDULES).findOneAndDelete(new Document("_id", key));
		assertThat(stored).as("the stored schedule").isNotNull();
		stored.put("_id", newKey);
		mongo.getCollection(SCHEDULES).insertOne(stored);
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		return aWorkflowOf(owner, name, "{ \"timeZone\": \"Europe/Berlin\" }");
	}

	private String aWorkflowOf(LoggedInUser owner, String name, String settings) {
		String workflow = WorkflowFixture.withSettings(settings).put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void share(LoggedInUser owner, String workflow, String body) {
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
