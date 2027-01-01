package io.opencelium.core.workflow.settings;

import java.nio.file.Path;
import java.util.List;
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

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;

import static io.opencelium.core.testsupport.SettingsRequests.changeBody;
import static io.opencelium.core.testsupport.SettingsRequests.valuePath;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * An admin reads and changes the 3 admin settings of the workflows through the settings API:
 * <ul>
 * <li>{@code workflows.time-zone}, the time zone of the tenant: a zone name, without a value by default. The value
 * {@code null} removes the zone name. An offset is no zone name.</li>
 * <li>{@code runs.max-duration-hours}, the longest run time of each workflow: 1 or more, with the default 24.</li>
 * <li>{@code runs.max-full-logs}, the largest number of full logs that a workflow keeps: 1 or more, with the default
 * 10.</li>
 * </ul>
 * The first is a setting of the tenant, and core keeps it in the tenant settings. The 2 others are settings of the
 * installation. Their largest number is 2,147,483,647, the end of the number type of a setting. In the self-host mode,
 * the default admin is the tenant admin and an installation admin.
 * <p>
 * The host has the time zone {@code Asia/Kathmandu}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowAdminSettingsIntegrationTest {

	private static final String TIME_ZONE = "workflows.time-zone";

	private static final String TIME_ZONE_OF_THE_HOST = "Asia/Kathmandu";

	private static final String INSTALLATION_SETTINGS = "settings";

	private static final String TENANT_SETTINGS = "tenant_settings";

	private static final TimeZone BEFORE = TimeZone.getDefault();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowAdminSettingsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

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
		for (String collection : List.of(INSTALLATION_SETTINGS, TENANT_SETTINGS)) {
			mongo.getCollection(collection).deleteMany(new Document());
		}
	}

	@Test
	void getGivesTheDefaultOfEachAdminSettingWhenTheInstallationIsNew() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.workflows").asMap().containsEntry("time-zone", null);
		assertThat(read).bodyJson().extractingPath("$.runs").asMap()
			.containsEntry("max-duration-hours", 24)
			.containsEntry("max-full-logs", 10);
	}

	/** The last zone name is the time zone of the host: core must keep it, because the host can change. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Asia/Tashkent", "UTC", TIME_ZONE_OF_THE_HOST })
	void getGivesTheZoneNameFromTheTenantSettingsWhenTheTenantAdminSetsIt(String zoneName) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = setTheTimeZone(admin, "\"" + zoneName + "\"");

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(TIME_ZONE)).isEqualTo(zoneName);
		assertTimeZone(admin, zoneName);
		Document tenantSettings = mongo.getCollection(TENANT_SETTINGS).find().first();
		assertThat(tenantSettings).as("the document of the tenant settings").isNotNull();
		assertThat(tenantSettings.getEmbedded(List.of("values", "workflows", "time-zone"), String.class))
			.as("the stored zone name")
			.isEqualTo(zoneName);
		assertThat(mongo.getCollection(INSTALLATION_SETTINGS).countDocuments()).as("the installation settings").isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"+02:00\"", "\"GMT+02:00\"", "\"UTC+2\"", "\"Z\"", "\"EST\"", "\"SystemV/PST8PDT\"",
			"\"Mars/Phobos\"", "\"europe/berlin\"", "\"\"", "2", "[\"Europe/Berlin\"]" })
	void patchGivesInvalidSettingsAndKeepsTheZoneNameWhenTheValueIsNoZoneName(String value) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(setTheTimeZone(admin, "\"Europe/Berlin\"")).as("the change before the refused one").hasStatusOk();

		MvcTestResult change = setTheTimeZone(admin, value);

		assertInvalidValue(change, TIME_ZONE);
		assertTimeZone(admin, "Europe/Berlin");
	}

	@Test
	void patchRemovesTheZoneNameWhenTheValueIsNull() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(setTheTimeZone(admin, "\"Asia/Tashkent\"")).as("the change before the reset").hasStatusOk();

		MvcTestResult change = setTheTimeZone(admin, "null");

		assertThat(change).as("the reset").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.workflows").asMap().containsEntry("time-zone", null);
		assertTimeZone(admin, null);
	}

	@ParameterizedTest(name = "{0} to {1}")
	@CsvSource({ "runs.max-duration-hours, 1000", "runs.max-duration-hours, 1", "runs.max-duration-hours, 2147483647",
			"runs.max-full-logs, 1000", "runs.max-full-logs, 1", "runs.max-full-logs, 2147483647" })
	void getGivesTheAdminLimitFromTheInstallationSettingsWhenAnInstallationAdminSetsIt(String key, int value) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = SettingsRequests.change(mvc, admin, changeBody(key, String.valueOf(value)));

		assertThat(change).as("the change").hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(key)).isEqualTo(value);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(valuePath(key)).isEqualTo(value);
		assertKeptForTheInstallation(new Document(key.substring("runs.".length()), value));
	}

	/** An earlier core had the setting {@code runs.full-log-permitted}, and its value stays in the database. */
	@Test
	void getAndPatchGiveOnlyTheSettingsOfCoreWhenTheDatabaseHasAValueOfARemovedSetting() {
		mongo.getCollection(INSTALLATION_SETTINGS).insertOne(new Document("_id", "installation").append("runs",
				new Document("full-log-permitted", false).append("max-full-logs", 5)));
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult read = SettingsRequests.read(mvc, admin);
		MvcTestResult change = SettingsRequests.change(mvc, admin, changeBody("runs.max-full-logs", "7"));

		assertThat(read).as("the read").hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.runs").asMap()
			.containsEntry("max-full-logs", 5)
			.doesNotContainKey("full-log-permitted");
		assertThat(change).as("the change").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$.runs").asMap()
			.containsEntry("max-full-logs", 7)
			.doesNotContainKey("full-log-permitted");
	}

	/** The number 2,147,483,648 is 1 above the largest number of a setting. */
	@ParameterizedTest(name = "{0} to {1}")
	@CsvSource({ "runs.max-duration-hours, 0", "runs.max-duration-hours, -1", "runs.max-duration-hours, 2147483648",
			"runs.max-duration-hours, 1.5", "runs.max-duration-hours, \"24\"", "runs.max-full-logs, 0",
			"runs.max-full-logs, -1", "runs.max-full-logs, 2147483648" })
	void patchGivesInvalidSettingsAndChangesNothingWhenTheValueOfTheAdminLimitIsNotPermitted(String key,
			String value) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				changeBody(key, value));

		assertInvalidValue(change, key);
		assertThat(mongo.getCollection(INSTALLATION_SETTINGS).countDocuments()).as("the installation settings").isZero();
	}

	private MvcTestResult setTheTimeZone(String admin, String json) {
		return SettingsRequests.change(mvc, admin, changeBody(TIME_ZONE, json));
	}

	/** @param zoneName the zone name that a new read must give; {@code null} for no value */
	private void assertTimeZone(String admin, String zoneName) {
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).as("the read").hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$.workflows").asMap().containsEntry("time-zone", zoneName);
	}

	/** The change names 1 incorrect setting key. */
	private static void assertInvalidValue(MvcTestResult change, String key) {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(key);
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
	}

	/** @param runs the only stored values of the setting group {@code runs} */
	private void assertKeptForTheInstallation(Document runs) {
		assertThat(mongo.getCollection(INSTALLATION_SETTINGS).find(new Document("_id", "installation")).first())
			.as("the document of the installation settings")
			.isNotNull()
			.containsEntry("runs", runs);
		assertThat(mongo.getCollection(TENANT_SETTINGS).countDocuments()).as("the tenant settings").isZero();
	}

}
