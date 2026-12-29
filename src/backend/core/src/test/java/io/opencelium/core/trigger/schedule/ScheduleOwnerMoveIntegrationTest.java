package io.opencelium.core.trigger.schedule;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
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

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ScheduleOwnerMoveIntegrationTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String SCHEDULES = "schedules";

	private static final String SCHEDULE_NAME = "Each day";

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String EACH_MORNING = "0 0 8 * * *";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleOwnerMoveIntegrationTest.class, () -> dataDir);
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
	void removeEachScheduleAndSetTheClock() {
		mongo.getCollection(SCHEDULES).deleteMany(new Document());
		CLOCK.set(NOW);
	}

	@Test
	void deleteOfAUserSwitchesOffOnlyTheSchedulesOfItsWorkflowsWhenTheWorkflowsGetANewOwner() {
		LoggedInUser ben = aMember();
		LoggedInUser newOwner = aMember();
		LoggedInUser dora = aMember();
		String workflow = aWorkflowOf(ben, "Sync tickets");
		String otherWorkflow = aWorkflowOf(ben, "Sync orders");
		String workflowOfDora = aWorkflowOf(dora, "Sync tickets");
		share(dora, workflowOfDora, ben, "edit");
		String eachMorning = aScheduleOf(ben, workflow, EACH_MORNING, true);
		String eachMinute = aScheduleOf(ben, workflow, EACH_MINUTE, true);
		String offBefore = aScheduleOf(ben, workflow, EACH_MINUTE, false);
		String ofTheOtherWorkflow = aScheduleOf(ben, otherWorkflow, EACH_MORNING, true);
		String ofDora = aScheduleOf(ben, workflowOfDora, EACH_MORNING, true);
		String ofTheNewOwner = aScheduleOf(newOwner, aWorkflowOf(newOwner, "Close tickets"), EACH_MINUTE, true);
		Map<String, @Nullable Object> eachMorningBefore = read(ben, eachMorning);
		Map<String, @Nullable Object> eachMinuteBefore = read(ben, eachMinute);
		Map<String, @Nullable Object> offBeforeBefore = read(ben, offBefore);
		Map<String, @Nullable Object> ofTheOtherWorkflowBefore = read(ben, ofTheOtherWorkflow);
		Map<String, @Nullable Object> ofDoraBefore = read(dora, ofDora);
		Map<String, @Nullable Object> ofTheNewOwnerBefore = read(newOwner, ofTheNewOwner);

		MvcTestResult delete = UserRequests.delete(mvc, anAdmin().sessionJwt(), ben.userId(), newOwner.userId());

		assertDeleted(delete);
		assertThat(read(newOwner, eachMorning)).isEqualTo(switchedOff(eachMorningBefore));
		assertThat(read(newOwner, eachMinute)).isEqualTo(switchedOff(eachMinuteBefore));
		assertThat(read(newOwner, ofTheOtherWorkflow)).isEqualTo(switchedOff(ofTheOtherWorkflowBefore));
		assertThat(read(newOwner, offBefore)).as("the schedule that was off before").isEqualTo(offBeforeBefore);
		assertThat(read(dora, ofDora)).as("the schedule of a workflow of another owner").isEqualTo(ofDoraBefore)
			.containsEntry("enabled", true);
		assertThat(read(newOwner, ofTheNewOwner)).as("the schedule that the new owner had before")
			.isEqualTo(ofTheNewOwnerBefore)
			.containsEntry("enabled", true);
	}

	@Test
	void switchListGivesTheNextTimeAfterNowWhenAnEditorSwitchesTheScheduleOnAfterTheMove() {
		LoggedInUser admin = anAdmin();
		LoggedInUser ben = aMember();
		LoggedInUser editor = aMember();
		String workflow = aWorkflowOf(ben, "Sync tickets");
		share(ben, workflow, editor, "edit");
		String key = aScheduleOf(ben, workflow, EACH_MINUTE, true);
		assertDeleted(UserRequests.delete(mvc, admin.sessionJwt(), ben.userId()));
		assertThat(read(admin, key)).as("the read of the new owner after the move")
			.containsEntry("enabled", false)
			.containsEntry("nextRunAt", null);
		CLOCK.advance(Duration.ofMinutes(5));

		MvcTestResult response = ScheduleRequests.switchList(mvc, editor.sessionJwt(),
				ScheduleRequests.switchBody(true, key));

		assertThat(response).as("the switch-on").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(read(editor, key)).containsEntry("enabled", true)
			.containsEntry("nextRunAt", "2030-01-02T02:06:00Z")
			.containsEntry("access", "edit");
	}

	/// The self-host mode has only 1 tenant, so the test moves 1 of the 2 stored schedules to another tenant.
	@Test
	void deleteOfAUserChangesNoScheduleOfAnotherTenantWhenItSwitchesTheScheduleOfTheCurrentTenantOff() {
		LoggedInUser ben = aMember();
		LoggedInUser newOwner = aMember();
		String workflow = aWorkflowOf(ben, "Sync tickets");
		String key = aScheduleOf(ben, workflow, EACH_MORNING, true);
		String elsewhere = aScheduleOf(ben, workflow, EACH_MORNING, true);
		mongo.getCollection(SCHEDULES)
			.updateOne(new Document("_id", elsewhere),
					new Document("$set", new Document("tenantId", "another-tenant")));
		Document elsewhereBefore = scheduleDocument(elsewhere);

		MvcTestResult delete = UserRequests.delete(mvc, anAdmin().sessionJwt(), ben.userId(), newOwner.userId());

		assertDeleted(delete);
		assertThat(read(newOwner, key)).containsEntry("enabled", false);
		assertThat(scheduleDocument(elsewhere)).as("the schedule of the other tenant")
			.isEqualTo(elsewhereBefore)
			.containsEntry("tenantId", "another-tenant")
			.containsEntry("enabled", true);
	}

	@Test
	void deleteOfAUserWrites1LogLineWithTheKeysInPlaceOfTheNamesWhenItSwitchesAScheduleOff(CapturedOutput output) {
		LoggedInUser ben = aMember();
		LoggedInUser newOwner = aMember();
		String workflow = aWorkflowOf(ben, "Sync tickets");
		String key = aScheduleOf(ben, workflow, EACH_MORNING, true);
		LoggedInUser admin = anAdmin();
		int before = output.getAll().length();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), ben.userId(), newOwner.userId());

		assertDeleted(delete);
		assertThat(linesWith(output, before, key)).as("the log lines with the schedule key")
			.singleElement()
			.asString()
			.contains(" INFO ", workflow)
			.doesNotContain(SCHEDULE_NAME, "Sync tickets");
	}

	/// The make of the schedule writes a line with the same key, so only the lines after `from` count.
	private static List<String> linesWith(CapturedOutput output, int from, String key) {
		return output.getAll().substring(from).lines().filter(line -> line.contains(key)).toList();
	}

	private static void assertDeleted(MvcTestResult delete) {
		assertThat(delete).as("the delete of the OpenCelium user").hasStatus(HttpStatus.NO_CONTENT);
	}

	private static Map<String, @Nullable Object> switchedOff(Map<String, @Nullable Object> read) {
		assertThat(read).as("the schedule before the move").containsEntry("enabled", true);
		Map<String, @Nullable Object> changed = new HashMap<>(read);
		changed.put("enabled", false);
		changed.put("nextRunAt", null);
		return changed;
	}

	private Map<String, @Nullable Object> read(LoggedInUser reader, String key) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, reader.sessionJwt(), key));
	}

	private Document scheduleDocument(String key) {
		Document stored = mongo.getCollection(SCHEDULES).find(new Document("_id", key)).first();
		assertThat(stored).as("the stored schedule").isNotNull();
		return stored;
	}

	private String aScheduleOf(LoggedInUser sender, String workflow, String cron, boolean enabled) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, sender.sessionJwt(),
				ScheduleRequests.makeBody(workflow, SCHEDULE_NAME, cron, enabled)));
	}

	private String aWorkflowOf(LoggedInUser owner, String name) {
		String workflow = WorkflowFixture.withoutARequest().put("name", name).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow));
	}

	private void share(LoggedInUser owner, String workflow, LoggedInUser user, String level) {
		String body = InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level);
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow, body)).as("the share of the workflow")
			.hasStatusOk();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

}
