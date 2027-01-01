package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read form of a workflow has the field {@code appliedSettings} beside {@code settings}: the settings that the next
 * run of the workflow uses. Each one is the choice of the workflow, the admin limit or the default. An admin sets the
 * time zone of the tenant and the admin limits through the settings API, and the next read of each workflow shows the
 * change. The field {@code settings} has only the choices as saved, also a choice above an admin limit that is lower
 * now.
 * <p>
 * An HTTP client can send the full read form as the body of a make or of a {@code PUT}. Core ignores
 * {@code appliedSettings} there, so a default does not become a choice.
 * <p>
 * The host has the time zone {@code Asia/Kathmandu}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class AppliedSettingsIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String SETTINGS = "settings";

	private static final String APPLIED_SETTINGS = "appliedSettings";

	private static final String TIME_ZONE_OF_THE_HOST = "Asia/Kathmandu";

	private static final String TIME_ZONE = "workflows.time-zone";

	/** The second start of a workflow without a choice: 1 text, which applies to each kind of start. */
	private static final String DEFAULT_SECOND_START = "parallel";

	/** The full log of a workflow without a choice. */
	private static final Map<String, Object> DEFAULT_FULL_LOG = Map.of("enabled", false, "keepSuccessful", 2,
			"keepFailed", 3);

	/** The applied settings of a workflow without a choice in a new installation. 24 hours are 86,400 seconds. */
	private static final Map<String, Object> EACH_DEFAULT = Map.of("timeZone", TIME_ZONE_OF_THE_HOST,
			"maxDurationSeconds", 86_400, "secondStart", DEFAULT_SECOND_START, "fullLog", DEFAULT_FULL_LOG);

	/**
	 * The settings of {@link WorkflowFixture#withEachSetting()}. The applied settings are the same while no choice is
	 * above an admin limit.
	 */
	private static final Map<String, Object> EACH_CHOICE = Map.of("timeZone", "Europe/Berlin", "maxDurationSeconds",
			600, "secondStart", "parallel", "fullLog",
			Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5));

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final TimeZone BEFORE = TimeZone.getDefault();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AppliedSettingsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The application starts after this method, so it reads this time zone from the host. */
	@BeforeAll
	static void setTheTimeZoneOfTheHost() {
		TimeZone.setDefault(TimeZone.getTimeZone(TIME_ZONE_OF_THE_HOST));
	}

	/** The time zone belongs to the JVM, so it must not stay for the next test class. */
	@AfterAll
	static void setTheTimeZoneAsBefore() {
		TimeZone.setDefault(BEFORE);
	}

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		for (String collection : List.of("settings", "tenant_settings")) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
	}

	@Test
	void makeAndReadGiveEachDefaultWhenTheWorkflowHasNoChoiceAndTheInstallationIsNew() {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, WorkflowFixture.withSettings("{}"));

		assertThat(WorkflowRequests.fieldsOf(make)).as("the make").containsEntry(APPLIED_SETTINGS, EACH_DEFAULT);
		assertThat(readBy(owner, WorkflowRequests.keyOf(make))).as("the read")
			.containsEntry(APPLIED_SETTINGS, EACH_DEFAULT)
			.containsEntry(SETTINGS, Map.of());
	}

	@Test
	void readGivesTheTimeZoneOfTheTenantUntilTheTenantAdminRemovesItWhenTheWorkflowHasNoChoice() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings("{}")));

		setAdminSetting(TIME_ZONE, "\"Asia/Tashkent\"");
		Map<String, Object> withTheTimeZone = readBy(owner, key);
		setAdminSetting(TIME_ZONE, "null");
		Map<String, Object> withoutTheTimeZone = readBy(owner, key);

		assertThat(withTheTimeZone).as("the read with the time zone of the tenant")
			.containsEntry(APPLIED_SETTINGS, Map.of("timeZone", "Asia/Tashkent", "maxDurationSeconds", 86_400,
					"secondStart", DEFAULT_SECOND_START, "fullLog", DEFAULT_FULL_LOG))
			.containsEntry(SETTINGS, Map.of());
		assertThat(withoutTheTimeZone).as("the read without the time zone of the tenant")
			.containsEntry(APPLIED_SETTINGS, EACH_DEFAULT);
	}

	@Test
	void readGivesEachChoiceWhenTheWorkflowHasEachSettingAndTheTenantHasATimeZone() {
		setAdminSetting(TIME_ZONE, "\"Asia/Tashkent\"");
		LoggedInUser owner = aMember();

		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withEachSetting()));

		assertThat(readBy(owner, key)).containsEntry(APPLIED_SETTINGS, EACH_CHOICE)
			.containsEntry(SETTINGS, EACH_CHOICE);
	}

	/** An installation admin lowers each limit after the save, and then permits the choices again. */
	@Test
	void readGivesTheLimitsOnlyWhileTheChoicesAreAboveThemWhenAnInstallationAdminLowersTheLimits() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings("""
				{ "maxDurationSeconds": 7200, "fullLog": { "enabled": true, "keepSuccessful": 4, "keepFailed": 5 } }
				""")));
		Map<String, Object> choices = Map.of("maxDurationSeconds", 7200, "fullLog",
				Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5));

		setAdminSetting("runs.max-duration-hours", "1");
		setAdminSetting("runs.max-full-logs", "4");
		Map<String, Object> withLowerLimits = readBy(owner, key);
		setAdminSetting("runs.max-duration-hours", "2");
		setAdminSetting("runs.max-full-logs", "5");
		Map<String, Object> withHigherLimits = readBy(owner, key);

		assertThat(withLowerLimits).as("the read with the lower limits")
			.containsEntry(APPLIED_SETTINGS,
					Map.of("timeZone", TIME_ZONE_OF_THE_HOST, "maxDurationSeconds", 3600, "secondStart",
							DEFAULT_SECOND_START, "fullLog",
							Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 4)))
			.containsEntry(SETTINGS, choices);
		assertThat(withHigherLimits).as("the read with the higher limits")
			.containsEntry(APPLIED_SETTINGS,
					Map.of("timeZone", TIME_ZONE_OF_THE_HOST, "maxDurationSeconds", 7200, "secondStart",
							DEFAULT_SECOND_START, "fullLog",
							Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5)))
			.containsEntry(SETTINGS, choices);
	}

	/** An earlier core had the setting {@code runs.full-log-permitted}, and its value stays in the database. */
	@Test
	void makeAndReadGiveTheFullLogWithoutAWarningWhenTheDatabaseHasAValueOfARemovedSetting() {
		mongo.getCollection("settings").insertOne(
				new Document("_id", "installation").append("runs", new Document("full-log-permitted", false)));
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, WorkflowFixture.withSettings("{ \"fullLog\": { \"enabled\": true } }"));

		assertThat(make).as("the make").hasStatus(HttpStatus.CREATED);
		assertThat(readBy(owner, WorkflowRequests.keyOf(make)))
			.containsEntry(APPLIED_SETTINGS,
					Map.of("timeZone", TIME_ZONE_OF_THE_HOST, "maxDurationSeconds", 86_400, "secondStart",
							DEFAULT_SECOND_START, "fullLog",
							Map.of("enabled", true, "keepSuccessful", 2, "keepFailed", 3)))
			.containsEntry("warnings", List.of());
	}

	/** The largest limit is 2,147,483,647 hours, and its seconds need 64 bits. */
	@ParameterizedTest(name = "{0} hours and {2} full logs")
	@CsvSource({ "1, 3600, 1, 1, 1", "1000, 3600000, 2, 2, 2", "2147483647, 7730941129200, 100, 2, 3" })
	void readGivesTheLimitInPlaceOfAHigherDefaultWhenTheWorkflowHasNoChoice(int maxDurationHours,
			long maxDurationSeconds, int maxFullLogs, int keepSuccessful, int keepFailed) {
		setAdminSetting("runs.max-duration-hours", String.valueOf(maxDurationHours));
		setAdminSetting("runs.max-full-logs", String.valueOf(maxFullLogs));
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings("{}")));

		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.appliedSettings.maxDurationSeconds").asNumber()
			.satisfies(seconds -> assertThat(seconds.longValue()).isEqualTo(maxDurationSeconds));
		assertThat(read).bodyJson().extractingPath("$.appliedSettings.fullLog")
			.isEqualTo(Map.of("enabled", false, "keepSuccessful", keepSuccessful, "keepFailed", keepFailed));
	}

	/** After the change, the workflow follows a new time zone of the tenant: the default did not become a choice. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{}                                             | 86400
			{ "maxDurationSeconds": 600 }                  | 600
			""")
	void changeKeepsOnlyTheChoicesWhenTheBodyIsTheFullReadForm(String settings, int maxDurationSeconds) {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings(settings)));
		String readForm = LoginRequests.bodyOf(WorkflowRequests.read(mvc, owner.sessionJwt(), key));
		assertThat(WorkflowRequests.fieldsOf(readForm)).as("the read form").containsKey(APPLIED_SETTINGS);

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, readForm);
		setAdminSetting(TIME_ZONE, "\"Asia/Tashkent\"");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).as("the read form of the change")
			.containsEntry(SETTINGS, WorkflowRequests.fieldsOf(settings));
		assertThat(readBy(owner, key)).as("the read with a new time zone of the tenant")
			.containsEntry(SETTINGS, WorkflowRequests.fieldsOf(settings))
			.containsEntry(APPLIED_SETTINGS, Map.of("timeZone", "Asia/Tashkent", "maxDurationSeconds",
					maxDurationSeconds, "secondStart", DEFAULT_SECOND_START, "fullLog", DEFAULT_FULL_LOG));
	}

	/** The field has no rule, so also a value that no read form has is no error. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {
			"{ \"timeZone\": \"Europe/Berlin\", \"maxDurationSeconds\": 60, \"secondStart\": \"skip\" }",
			"{ \"timeZone\": \"+02:00\", \"secondStart\": \"queue\", \"colour\": \"red\" }", "5", "null" })
	void makeCheckAndChangeIgnoreTheAppliedSettingsWhenTheBodyHasThem(String appliedSettings) {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withSettings("{}");
		workflow.set(APPLIED_SETTINGS, JSON.readTree(appliedSettings));

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow.toString());
		MvcTestResult make = make(owner, workflow);
		String key = WorkflowRequests.keyOf(make);
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, workflow.toString());

		assertThat(check).as("the check").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(check)).as("the check").containsEntry("errors", List.of());
		assertThat(WorkflowRequests.fieldsOf(make)).as("the make").containsEntry(SETTINGS, Map.of())
			.containsEntry(APPLIED_SETTINGS, EACH_DEFAULT);
		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).as("the change").containsEntry(SETTINGS, Map.of())
			.containsEntry(APPLIED_SETTINGS, EACH_DEFAULT);
	}

	@Test
	void changeAndPatchGiveTheAppliedSettingsOfTheNewChoicesWhenTheOwnerChangesTheSettings() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings("{}")));

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				WorkflowFixture.withSettings("{ \"secondStart\": \"skip\", \"fullLog\": { \"enabled\": true } }")
					.toString());
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, SECOND_ETAG, """
				[ { "op": "remove", "path": "/settings/secondStart" } ]
				""");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).as("the change")
			.containsEntry(APPLIED_SETTINGS, Map.of("timeZone", TIME_ZONE_OF_THE_HOST, "maxDurationSeconds", 86_400,
					"secondStart", "skip", "fullLog",
					Map.of("enabled", true, "keepSuccessful", 2, "keepFailed", 3)));
		assertThat(patch).as("the patch").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(patch)).as("the patch")
			.containsEntry(APPLIED_SETTINGS, Map.of("timeZone", TIME_ZONE_OF_THE_HOST, "maxDurationSeconds", 86_400,
					"secondStart", DEFAULT_SECOND_START, "fullLog",
					Map.of("enabled", true, "keepSuccessful", 2, "keepFailed", 3)));
	}

	/** The reader is no admin, so it cannot read the admin settings in the settings API. */
	@Test
	void readGivesTheAppliedSettingsWhenTheAccessLevelOfTheReaderIsView() {
		LoggedInUser reader = aMember();
		String key = WorkflowRequests.keyOf(make(aMember(), WorkflowFixture.withEachSetting()));
		StoredWorkflows.setField(mongo, key, "acl", List.of(userEntry(reader, "view")));

		assertThat(readBy(reader, key)).containsEntry("access", "view")
			.containsEntry(APPLIED_SETTINGS, EACH_CHOICE);
	}

	/**
	 * The settings API refuses such a value, so only a change in the database can give it. No request uses the default in
	 * its place, also not the check, which compares the longest run time of the body with the admin limit.
	 */
	@Test
	void makeReadChangeAndCheckGiveStatus500AndKeepNothingWhenTheStoredValueOfAnAdminSettingIsUnreadable() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings("{}")));
		Document before = StoredWorkflows.workflow(mongo, key);
		long workflows = mongo.getCollection(StoredWorkflows.COLLECTION).countDocuments();
		mongo.getCollection("settings").insertOne(new Document("_id", "installation").append("runs",
				new Document("max-duration-hours", "unreadable-marker")));

		MvcTestResult make = make(owner, WorkflowFixture.withSettings("{}").put("name", "Sync orders"));
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				WorkflowFixture.withEachSetting().toString());
		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(),
				WorkflowFixture.withEachSetting().toString());

		LoginRequests.assertProblem(make, HttpStatus.INTERNAL_SERVER_ERROR, "make-failed");
		LoginRequests.assertProblem(read, HttpStatus.INTERNAL_SERVER_ERROR, "read-failed");
		LoginRequests.assertProblem(change, HttpStatus.INTERNAL_SERVER_ERROR, "change-failed");
		LoginRequests.assertProblem(check, HttpStatus.INTERNAL_SERVER_ERROR, "check-failed");
		assertThat(List.of(make, read, change, check)).as("the responses")
			.allSatisfy(response -> assertThat(response).bodyText().doesNotContain("unreadable-marker"));
		assertThat(mongo.getCollection(StoredWorkflows.COLLECTION).countDocuments()).as("the stored workflows")
			.isEqualTo(workflows);
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
	}

	/** The default admin changes 1 admin setting through the settings API, and core must keep the change. */
	private void setAdminSetting(String key, String json) {
		SettingsRequests.set(mvc, key, json);
	}

	private MvcTestResult make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString());
	}

	/** The fields of the read form for the reader, who must have access. */
	private Map<String, Object> readBy(LoggedInUser reader, String key) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the workflow").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
