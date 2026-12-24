package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The 3 admin limits and the settings of a workflow. Core refuses a make, a {@code PUT} and a {@code PATCH} with a new or
 * changed choice above an admin limit: 400, {@code invalid-workflow} and the error {@code above-admin-limit} with the
 * JSON Pointer of the setting. The message has the setting key and the number of the limit, because an OpenCelium user
 * without the role of an installation admin cannot read the limit. For a full log that is not permitted, it has only the
 * setting key.
 * <p>
 * An installation admin can lower a limit after the save. Core keeps the stored choice, and a read gives a warning with
 * the same code and message until the limit permits the choice again. A save without a change of that choice gives the
 * warning too, and core keeps it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class AdminLimitIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String SETTINGS = "settings";

	private static final String CODE = "above-admin-limit";

	private static final String MAX_DURATION_HOURS = "runs.max-duration-hours";

	private static final String FULL_LOG_PERMITTED = "runs.full-log-permitted";

	private static final String MAX_FULL_LOGS = "runs.max-full-logs";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AdminLimitIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** Each test starts with the limits of a new installation: 24 hours, a permitted full log and 10 full logs. */
	@BeforeEach
	void removeTheAdminLimitsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
	}

	/** 25 hours are 90,000 seconds. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{ "maxDurationSeconds": 90000 }         | /settings/maxDurationSeconds     | runs.max-duration-hours | 24 hours
			{ "fullLog": { "keepSuccessful": 11 } } | /settings/fullLog/keepSuccessful | runs.max-full-logs      | 10
			{ "fullLog": { "keepFailed": 11 } }     | /settings/fullLog/keepFailed     | runs.max-full-logs      | 10
			""")
	void saveGivesTheErrorWithTheLimitAndKeepsNothingWhenANumberIsAboveItsAdminLimit(String settings, String path,
			String settingKey, String limit) {
		assertEachSaveRefused(settings, path, settingKey, limit);
	}

	@Test
	void saveGivesTheErrorWithTheSettingKeyAndKeepsNothingWhenTheFullLogIsNotPermitted() {
		setAdminSetting(FULL_LOG_PERMITTED, "false");

		assertEachSaveRefused("{ \"fullLog\": { \"enabled\": true } }", "/settings/fullLog/enabled",
				FULL_LOG_PERMITTED, null);
	}

	/** An installation admin lowers the limit after the save, and later permits the choice again. */
	@ParameterizedTest(name = "{0} with {1} {2}")
	@CsvSource(delimiter = '|', textBlock = """
			{ "maxDurationSeconds": 7200 }         | runs.max-duration-hours | 1     | 2    | /settings/maxDurationSeconds     | 1 hour
			{ "fullLog": { "keepSuccessful": 4 } } | runs.max-full-logs      | 3     | 4    | /settings/fullLog/keepSuccessful | 3
			{ "fullLog": { "keepFailed": 4 } }     | runs.max-full-logs      | 3     | 4    | /settings/fullLog/keepFailed     | 3
			{ "fullLog": { "enabled": true } }     | runs.full-log-permitted | false | true | /settings/fullLog/enabled        |
			""")
	void readGivesTheWarningAndTheStoredChoiceUntilTheAdminLimitPermitsTheChoiceAgain(String settings,
			String settingKey, String lowered, String permitting, String path, String limit) {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings(settings)));

		setAdminSetting(settingKey, lowered);
		Map<String, Object> withTheLoweredLimit = readBy(owner, key);
		setAdminSetting(settingKey, permitting);
		Map<String, Object> withTheHigherLimit = readBy(owner, key);

		assertOnlyFinding(withTheLoweredLimit, "warnings", path, settingKey, limit);
		assertThat(withTheLoweredLimit).as("the read with the lowered limit")
			.containsEntry(SETTINGS, WorkflowRequests.fieldsOf(settings));
		assertThat(withTheHigherLimit).as("the read with the higher limit")
			.containsEntry("warnings", List.of())
			.containsEntry(SETTINGS, WorkflowRequests.fieldsOf(settings));
	}

	/** Each of the 4 choices is above its limit after the save. */
	@Test
	void changeOfOnlyTheNameGivesStatus200WithTheWarningsWhenTheStoredChoicesAreAboveTheLoweredLimits() {
		LoggedInUser owner = aMember();
		String settings = """
				{ "maxDurationSeconds": 7200, "fullLog": { "enabled": true, "keepSuccessful": 4, "keepFailed": 5 } }
				""";
		ObjectNode workflow = WorkflowFixture.withSettings(settings);
		String key = WorkflowRequests.keyOf(make(owner, workflow));
		setAdminSetting(MAX_DURATION_HOURS, "1");
		setAdminSetting(FULL_LOG_PERMITTED, "false");
		setAdminSetting(MAX_FULL_LOGS, "3");

		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, """
				[ { "op": "replace", "path": "/name", "value": "Sync orders" } ]
				""");
		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, SECOND_ETAG,
				workflow.put("name", "Sync invoices").toString());

		assertThat(patch).as("the patch").hasStatusOk();
		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(patch)).as("the read form of the patch").containsEntry("name", "Sync orders");
		assertThat(WorkflowRequests.fieldsOf(change)).as("the read form of the change")
			.containsEntry("name", "Sync invoices");
		for (Map<String, Object> readForm : List.of(WorkflowRequests.fieldsOf(patch),
				WorkflowRequests.fieldsOf(change), readBy(owner, key))) {
			assertThat(readForm).containsEntry(SETTINGS, WorkflowRequests.fieldsOf(settings));
			assertThat(findingsOf(readForm, "warnings")).containsExactlyInAnyOrder(
					tuple(null, "/settings/maxDurationSeconds", CODE), tuple(null, "/settings/fullLog/enabled", CODE),
					tuple(null, "/settings/fullLog/keepSuccessful", CODE),
					tuple(null, "/settings/fullLog/keepFailed", CODE));
		}
	}

	/** The 2 stored choices are above the lowered limits. The change gives only 1 of them another number above its limit. */
	@Test
	void changeGivesTheErrorOfTheChangedChoiceAndTheWarningOfTheOtherOneWhenBothAreAboveTheLoweredLimits() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner,
				WorkflowFixture.withSettings("{ \"maxDurationSeconds\": 7200, \"fullLog\": { \"keepFailed\": 8 } }")));
		setAdminSetting(MAX_DURATION_HOURS, "1");
		setAdminSetting(MAX_FULL_LOGS, "5");
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, WorkflowFixture
			.withSettings("{ \"maxDurationSeconds\": 7200, \"fullLog\": { \"keepFailed\": 7 } }")
			.toString());

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-workflow");
		Map<String, Object> problem = WorkflowRequests.fieldsOf(change);
		assertOnlyFinding(problem, "errors", "/settings/fullLog/keepFailed", MAX_FULL_LOGS, "5");
		assertOnlyFinding(problem, "warnings", "/settings/maxDurationSeconds", MAX_DURATION_HOURS, "1 hour");
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow after the refused change")
			.isEqualTo(before);
	}

	/**
	 * Core refuses the settings in a make, in a {@code PUT} and in a {@code PATCH} of a workflow without a choice, each
	 * with 1 error, and keeps nothing.
	 */
	private void assertEachSaveRefused(String settings, String path, String settingKey, String limit) {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withSettings(settings);
		LoggedInUser ownerOfAStoredWorkflow = aMember();
		String key = WorkflowRequests.keyOf(make(ownerOfAStoredWorkflow, WorkflowFixture.withSettings("{}")));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult make = make(owner, workflow);
		MvcTestResult change = WorkflowRequests.change(mvc, ownerOfAStoredWorkflow.sessionJwt(), key, FIRST_ETAG,
				workflow.toString());
		MvcTestResult patch = WorkflowRequests.patch(mvc, ownerOfAStoredWorkflow.sessionJwt(), key, FIRST_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"/settings\", \"value\": " + settings + " } ]");

		for (MvcTestResult save : List.of(make, change, patch)) {
			LoginRequests.assertProblem(save, HttpStatus.BAD_REQUEST, "invalid-workflow");
			Map<String, Object> problem = WorkflowRequests.fieldsOf(save);
			assertOnlyFinding(problem, "errors", path, settingKey, limit);
			assertThat(problem).as("the warnings").containsEntry("warnings", List.of());
		}
		assertThat(WorkflowRequests.entriesOf(WorkflowRequests.list(mvc, owner.sessionJwt())))
			.as("the workflows after the refused make")
			.isEmpty();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow after the refused changes")
			.isEqualTo(before);
	}

	/**
	 * The list of the response has 1 finding, without an alias. Its message has the setting key and the limit.
	 *
	 * @param list  {@code errors} or {@code warnings}
	 * @param limit the number of the limit, for example {@code 24 hours}; {@code null} for a limit without a number
	 */
	private static void assertOnlyFinding(Map<String, Object> response, String list, String path, String settingKey,
			String limit) {
		assertThat(response).as("the response").containsKey(list);
		assertThat((List<?>) response.get(list)).as("the %s", list)
			.singleElement(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsOnlyKeys("path", "code", "message")
			.containsEntry("path", path)
			.containsEntry("code", CODE)
			.hasEntrySatisfying("message", message -> assertMessage((String) message, settingKey, limit));
	}

	/** The message has the limit as whole words: 1 is not in 10, and 1 hour is not in 1 hours. */
	private static void assertMessage(String message, String settingKey, String limit) {
		assertThat(message).contains(settingKey);
		if (limit == null) {
			assertThat(message).as("the message without a number").doesNotContainPattern("\\d");
		}
		else {
			assertThat(message).containsPattern("\\b" + limit + "\\b");
		}
	}

	/** The alias, the JSON Pointer and the code of each finding in the list {@code errors} or {@code warnings}. */
	private static List<Tuple> findingsOf(Map<String, Object> response, String list) {
		return ((List<?>) response.get(list)).stream()
			.map(entry -> (Map<?, ?>) entry)
			.map(entry -> tuple(entry.get("alias"), entry.get("path"), entry.get("code")))
			.toList();
	}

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
