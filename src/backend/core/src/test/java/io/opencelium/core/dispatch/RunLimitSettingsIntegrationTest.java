package io.opencelium.core.dispatch;

import java.nio.file.Path;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;

import static io.opencelium.core.testsupport.SettingsRequests.changeBody;
import static io.opencelium.core.testsupport.SettingsRequests.valuePath;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * An installation admin reads and changes the limits of a run through the settings API: 3 limits of the execution data,
 * 2 limits of the calculation of an expression, 2 limits of 1 script, the limit of the wait of a run, the limit of the
 * pages of 1 list, the limit of the size of 1 job message, the limit of the open runs, 2 limits of the waiting runs, the
 * longest downtime of the process of a run, and the crashes after which an open run fails.
 * Each limit is a whole number:
 * <ul>
 * <li>{@code runs.max-response-size-mb}, the largest body that a path reads: 1 to 100, with the default 20.</li>
 * <li>{@code runs.max-path-seconds}, the time of the evaluations of 1 answer: 1 to 60, with the default 5.</li>
 * <li>{@code runs.max-path-memory-mb}, the memory of the evaluations of 1 answer or of 1 kept value together: 128 to
 * 10000, with the default 1000.</li>
 * <li>{@code runs.max-expression-memory-mb}, the memory of the values of 1 calculation: 10 to 10000, with the default
 * 500.</li>
 * <li>{@code runs.max-expression-seconds}, the time of 1 calculation: 1 to 60, with the default 5.</li>
 * <li>{@code runs.max-script-seconds}, the time of 1 script: 1 to 60, with the default 5.</li>
 * <li>{@code runs.max-script-memory-mb}, the memory of 1 script: 32 to 1000, with the default 128.</li>
 * <li>{@code runs.max-wait-minutes}, the longest wait of a run for its start: 1 to 10080, with the default 60.</li>
 * <li>{@code runs.max-pages}, the pages that 1 node reads: 1 to 100000, with the default 10000.</li>
 * <li>{@code runs.max-job-message-size-mb}, the size of 1 job message: 1 to 100, with the default 15.</li>
 * <li>{@code runs.max-parallel}, the places for the open runs of each core process: 1 or more, with the default 20. The
 * largest whole number of a setting is 2147483647.</li>
 * <li>{@code runs.max-parallel-per-tenant}, the open runs of 1 tenant in the cloud mode: 1 or more, with the default 5.</li>
 * <li>{@code runs.max-waiting}, the waiting runs of 1 tenant: 1 or more, with the default 1000.</li>
 * <li>{@code runs.max-waiting-per-workflow}, the waiting runs of 1 workflow: 1 or more, with the default 500.</li>
 * <li>{@code runs.max-downtime-hours}, the longest downtime of the process of a run: 1 or more, with the default 24.</li>
 * <li>{@code runs.max-crashes}, the crashes after which an open run fails: 1 or more, with the default 3.</li>
 * </ul>
 * A value outside its bounds changes nothing, and the value {@code null} resets a limit to its default. Each limit is a
 * setting of the installation: core keeps it in the installation settings, and a feature reads it without a current
 * tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class RunLimitSettingsIntegrationTest {

	private static final String INSTALLATION_SETTINGS = "settings";

	private static final String TENANT_SETTINGS = "tenant_settings";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, RunLimitSettingsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	SettingReader settings;

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		mongo.getCollection(INSTALLATION_SETTINGS).deleteMany(new Document());
		mongo.getCollection(TENANT_SETTINGS).deleteMany(new Document());
	}

	@ParameterizedTest(name = "{0} is {1}")
	@CsvSource({ "runs.max-response-size-mb, 20", "runs.max-path-seconds, 5", "runs.max-path-memory-mb, 1000",
			"runs.max-expression-memory-mb, 500", "runs.max-expression-seconds, 5", "runs.max-wait-minutes, 60",
			"runs.max-pages, 10000", "runs.max-job-message-size-mb, 15",
			"runs.max-script-seconds, 5", "runs.max-script-memory-mb, 128", "runs.max-parallel, 20",
			"runs.max-parallel-per-tenant, 5",
			"runs.max-waiting, 1000", "runs.max-waiting-per-workflow, 500", "runs.max-downtime-hours, 24",
			"runs.max-crashes, 3" })
	void getGivesTheDefaultOfTheLimitWhenTheDatabaseHasNoValue(String key, int defaultValue) {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(valuePath(key)).isEqualTo(defaultValue);
	}

	@ParameterizedTest(name = "{0} to {1}")
	@CsvSource({ "runs.max-response-size-mb, 1", "runs.max-response-size-mb, 100", "runs.max-path-seconds, 1",
			"runs.max-path-seconds, 60", "runs.max-path-memory-mb, 128", "runs.max-path-memory-mb, 10000",
			"runs.max-expression-memory-mb, 10", "runs.max-expression-memory-mb, 10000",
			"runs.max-expression-seconds, 1", "runs.max-expression-seconds, 60", "runs.max-wait-minutes, 1",
			"runs.max-wait-minutes, 10080", "runs.max-pages, 1", "runs.max-pages, 100000",
			"runs.max-job-message-size-mb, 1", "runs.max-job-message-size-mb, 100",
			"runs.max-script-seconds, 1", "runs.max-script-seconds, 60",
			"runs.max-script-memory-mb, 32", "runs.max-script-memory-mb, 1000", "runs.max-parallel, 1",
			"runs.max-parallel, 2147483647", "runs.max-parallel-per-tenant, 1",
			"runs.max-parallel-per-tenant, 2147483647", "runs.max-waiting, 1", "runs.max-waiting, 2147483647",
			"runs.max-waiting-per-workflow, 1", "runs.max-waiting-per-workflow, 2147483647",
			"runs.max-downtime-hours, 1", "runs.max-downtime-hours, 2147483647", "runs.max-crashes, 1",
			"runs.max-crashes, 2147483647" })
	void patchGivesTheNewLimitWhenTheValueIsTheLowestOrTheHighestValidValue(String key, int value) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = SettingsRequests.change(mvc, admin, changeBody(key, String.valueOf(value)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(key)).isEqualTo(value);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(valuePath(key)).isEqualTo(value);
	}

	@ParameterizedTest(name = "{0} to {1}")
	@CsvSource({ "runs.max-response-size-mb, 0", "runs.max-response-size-mb, 101", "runs.max-path-seconds, 0",
			"runs.max-path-seconds, 61", "runs.max-path-memory-mb, 127", "runs.max-path-memory-mb, 10001",
			"runs.max-expression-memory-mb, 9", "runs.max-expression-memory-mb, 10001",
			"runs.max-expression-seconds, 0", "runs.max-expression-seconds, 61", "runs.max-wait-minutes, 0",
			"runs.max-wait-minutes, 10081", "runs.max-pages, 0", "runs.max-pages, 100001",
			"runs.max-job-message-size-mb, 0", "runs.max-job-message-size-mb, 101",
			"runs.max-script-seconds, 0", "runs.max-script-seconds, 61",
			"runs.max-script-memory-mb, 31", "runs.max-script-memory-mb, 1001", "runs.max-parallel, 0",
			"runs.max-parallel, -1", "runs.max-parallel-per-tenant, 0", "runs.max-parallel-per-tenant, -1",
			"runs.max-waiting, 0", "runs.max-waiting, -1",
			"runs.max-waiting-per-workflow, 0", "runs.max-waiting-per-workflow, -1", "runs.max-downtime-hours, 0",
			"runs.max-downtime-hours, -1", "runs.max-crashes, 0", "runs.max-crashes, -1" })
	void patchGivesInvalidSettingsAndChangesNothingWhenTheValueIsOutsideTheBoundsOfTheLimit(String key, int value) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				changeBody(key, String.valueOf(value)));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(key);
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(mongo.getCollection(INSTALLATION_SETTINGS).countDocuments()).isZero();
	}

	@ParameterizedTest(name = "{0} from {1} to {2}")
	@CsvSource({ "runs.max-response-size-mb, 50, 20", "runs.max-path-seconds, 30, 5",
			"runs.max-path-memory-mb, 512, 1000", "runs.max-expression-memory-mb, 50, 500",
			"runs.max-expression-seconds, 30, 5", "runs.max-wait-minutes, 1, 60", "runs.max-pages, 500, 10000",
			"runs.max-job-message-size-mb, 30, 15", "runs.max-script-seconds, 30, 5",
			"runs.max-script-memory-mb, 256, 128", "runs.max-parallel, 50, 20",
			"runs.max-parallel-per-tenant, 50, 5",
			"runs.max-waiting, 50, 1000", "runs.max-waiting-per-workflow, 50, 500",
			"runs.max-downtime-hours, 50, 24", "runs.max-crashes, 50, 3" })
	void patchGivesTheDefaultOfTheLimitWhenTheValueIsNull(String key, int changed, int defaultValue) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, changeBody(key, String.valueOf(changed))))
			.as("the change before the reset").hasStatusOk();

		MvcTestResult reset = SettingsRequests.change(mvc, admin, changeBody(key, "null"));

		assertThat(reset).hasStatusOk();
		assertThat(reset).bodyJson().extractingPath(valuePath(key)).isEqualTo(defaultValue);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(valuePath(key)).isEqualTo(defaultValue);
	}

	@ParameterizedTest(name = "{0} to {2}")
	@CsvSource({ "runs.max-response-size-mb, max-response-size-mb, 50", "runs.max-path-seconds, max-path-seconds, 30",
			"runs.max-path-memory-mb, max-path-memory-mb, 512",
			"runs.max-expression-memory-mb, max-expression-memory-mb, 50",
			"runs.max-expression-seconds, max-expression-seconds, 30", "runs.max-wait-minutes, max-wait-minutes, 1",
			"runs.max-pages, max-pages, 500", "runs.max-job-message-size-mb, max-job-message-size-mb, 30",
			"runs.max-script-seconds, max-script-seconds, 30",
			"runs.max-script-memory-mb, max-script-memory-mb, 256", "runs.max-parallel, max-parallel, 50",
			"runs.max-parallel-per-tenant, max-parallel-per-tenant, 50",
			"runs.max-waiting, max-waiting, 50",
			"runs.max-waiting-per-workflow, max-waiting-per-workflow, 50",
			"runs.max-downtime-hours, max-downtime-hours, 50", "runs.max-crashes, max-crashes, 50" })
	void patchKeepsTheLimitInTheInstallationSettingsWhenAnInstallationAdminChangesIt(String key, String name,
			int value) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				changeBody(key, String.valueOf(value)));

		assertThat(change).hasStatusOk();
		Document installation = mongo.getCollection(INSTALLATION_SETTINGS).find(new Document("_id", "installation"))
			.first();
		assertThat(installation).as("the document of the installation settings").isNotNull();
		assertThat(installation.get("runs")).isEqualTo(new Document(name, value));
		assertThat(mongo.getCollection(TENANT_SETTINGS).countDocuments()).as("the documents of the tenant settings")
			.isZero();
	}

	/** The test itself has no current tenant, so the read of a tenant setting would fail here. */
	@ParameterizedTest(name = "{0} from {1} to {2}")
	@CsvSource({ "runs.max-response-size-mb, 20, 50", "runs.max-path-seconds, 5, 30",
			"runs.max-path-memory-mb, 1000, 512", "runs.max-expression-memory-mb, 500, 50",
			"runs.max-expression-seconds, 5, 30", "runs.max-wait-minutes, 60, 1", "runs.max-pages, 10000, 500",
			"runs.max-job-message-size-mb, 15, 30", "runs.max-script-seconds, 5, 30",
			"runs.max-script-memory-mb, 128, 256", "runs.max-parallel, 20, 50",
			"runs.max-parallel-per-tenant, 5, 50",
			"runs.max-waiting, 1000, 50", "runs.max-waiting-per-workflow, 500, 50",
			"runs.max-downtime-hours, 24, 50", "runs.max-crashes, 3, 50" })
	void integerGivesTheChangedLimitWithoutACurrentTenantWhenAnInstallationAdminChangedIt(String key,
			int defaultValue, int changed) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(settings.integer(key)).as("the limit before the change").isEqualTo(defaultValue);

		assertThat(SettingsRequests.change(mvc, admin, changeBody(key, String.valueOf(changed))))
			.as("the change of the limit").hasStatusOk();

		assertThat(settings.integer(key)).as("the limit after the change").isEqualTo(changed);
	}

}
