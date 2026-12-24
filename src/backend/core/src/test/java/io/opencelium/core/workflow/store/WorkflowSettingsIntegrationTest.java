package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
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
import org.springframework.http.HttpHeaders;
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
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The owner of a workflow saves the field {@code settings} together with the workflow, and each read form gives the same
 * settings again. The settings have only the choices of the owner: core adds no default, and a workflow without a choice
 * has an empty object. An empty {@code fullLog} holds no choice. The list has no settings.
 * <p>
 * A {@code PUT} replaces all choices, so a {@code PUT} without {@code settings} removes each one. A {@code PATCH} on
 * {@code /settings} or on a path below it changes only that part. Each of the 2 gives the next revision number.
 * <p>
 * An incorrect setting refuses the save with 400 and {@code invalid-workflow}. The error has the JSON Pointer of the
 * setting and no alias, and the check endpoint gives the same error with the status code 200.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowSettingsIntegrationTest {

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String SETTINGS = "settings";

	/** The settings of {@link WorkflowFixture#withEachSetting()}. */
	private static final Map<String, Object> EACH_SETTING = Map.of("timeZone", "Europe/Berlin", "maxDurationSeconds",
			600, "secondStart", "parallel", "fullLog",
			Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5));

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowSettingsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** Each test starts with the admin limits of a new installation. */
	@BeforeEach
	void removeTheAdminLimitsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
	}

	@Test
	void makeAndReadGiveTheSameSettingsAndTheListGivesNoneWhenTheWorkflowHasEachSetting() {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, WorkflowFixture.withEachSetting());

		String key = WorkflowRequests.keyOf(make);
		assertThat(WorkflowRequests.fieldsOf(make)).as("the make").containsEntry(SETTINGS, EACH_SETTING);
		assertThat(readBy(owner, key, FIRST_ETAG)).as("the read").containsEntry(SETTINGS, EACH_SETTING);
		assertThat(WorkflowRequests.entriesOf(WorkflowRequests.list(mvc, owner.sessionJwt()))).as("the list")
			.singleElement(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsOnlyKeys("key", "name", "description", "owner", "access");
	}

	/** Core adds no default to the choices, also not in the object of the full log. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"timeZone\": \"UTC\" }", "{ \"maxDurationSeconds\": 86400 }",
			"{ \"secondStart\": \"wait\" }", "{ \"fullLog\": { \"enabled\": false } }",
			"{ \"fullLog\": { \"keepSuccessful\": 0 } }",
			"{ \"secondStart\": \"skip\", \"fullLog\": { \"keepFailed\": 3 } }" })
	void readGivesOnlyTheChoicesWhenTheWorkflowHasSomeSettings(String settings) {
		LoggedInUser owner = aMember();

		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings(settings)));

		assertThat(readBy(owner, key, FIRST_ETAG)).containsEntry(SETTINGS, WorkflowRequests.fieldsOf(settings));
	}

	/** The largest admin limit is 2,147,483,647 hours. These are 7,730,941,129,200 seconds, a number that needs 64 bits. */
	@Test
	void readGivesTheLongestRunTimeWhenItNeeds64BitsAndTheAdminLimitPermitsIt() {
		SettingsRequests.set(mvc, "runs.max-duration-hours", "2147483647");
		LoggedInUser owner = aMember();

		String key = WorkflowRequests
			.keyOf(make(owner, WorkflowFixture.withSettings("{ \"maxDurationSeconds\": 7730941129200 }")));

		assertThat(readBy(owner, key, FIRST_ETAG)).containsEntry(SETTINGS,
				Map.of("maxDurationSeconds", 7_730_941_129_200L));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("workflowsWithoutAChoice")
	void makeAndReadGiveAnEmptyObjectWhenTheWorkflowHasNoChoice(String form, ObjectNode workflow) {
		LoggedInUser owner = aMember();

		MvcTestResult make = make(owner, workflow);

		String key = WorkflowRequests.keyOf(make);
		assertThat(WorkflowRequests.fieldsOf(make)).as("the make").containsEntry(SETTINGS, Map.of());
		assertThat(readBy(owner, key, FIRST_ETAG)).as("the read").containsEntry(SETTINGS, Map.of());
	}

	static Stream<Arguments> workflowsWithoutAChoice() {
		return Stream.of(arguments("no field settings", withoutSettings()),
				arguments("empty settings", WorkflowFixture.withSettings("{}")),
				arguments("an empty full log", WorkflowFixture.withSettings("{ \"fullLog\": {} }")));
	}

	/** A workflow that core stored before it had settings has no such field. A patch can add the first choice to it. */
	@Test
	void readGivesAnEmptyObjectAndAPatchAddsAChoiceWhenTheStoredWorkflowHasNoSettings() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withEachSetting()));
		StoredWorkflows.removeField(mongo, key, SETTINGS);

		Map<String, Object> read = readBy(owner, key, FIRST_ETAG);
		MvcTestResult patch = patch(owner, key, """
				[ { "op": "add", "path": "/settings/timeZone", "value": "Asia/Tashkent" } ]
				""");

		assertThat(read).as("the read of the stored workflow").containsEntry(SETTINGS, Map.of());
		assertChanged(patch, owner, key, Map.of("timeZone", "Asia/Tashkent"));
	}

	@Test
	void changeRemovesEachChoiceWhenTheBodyHasNoSettings() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withEachSetting()));

		MvcTestResult change = change(owner, key, withoutSettings());

		assertChanged(change, owner, key, Map.of());
	}

	/** The stored workflow has each setting, and the body has 2 of them. */
	@Test
	void changeReplacesAllChoicesWhenTheBodyHasOtherSettings() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withEachSetting()));

		MvcTestResult change = change(owner, key, WorkflowFixture.withSettings("""
				{ "secondStart": "wait", "fullLog": { "keepFailed": 7 } }
				"""));

		assertChanged(change, owner, key, Map.of("secondStart", "wait", "fullLog", Map.of("keepFailed", 7)));
	}

	/** The read form after the patch differs from the one before it only in the time zone, which the next run uses. */
	@Test
	void patchChangesOnlyTheTimeZoneWhenThePathIsTheTimeZone() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withEachSetting()));
		Map<String, Object> readForm = readBy(owner, key, FIRST_ETAG);

		MvcTestResult patch = patch(owner, key, """
				[ { "op": "replace", "path": "/settings/timeZone", "value": "Asia/Tashkent" } ]
				""");

		readForm.put(SETTINGS, Map.of("timeZone", "Asia/Tashkent", "maxDurationSeconds", 600, "secondStart", "parallel",
				"fullLog", Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5)));
		readForm.put("appliedSettings", Map.of("timeZone", "Asia/Tashkent", "maxDurationSeconds", 600, "secondStart",
				Map.of("schedule", "parallel", "webhook", "parallel", "user", "parallel"), "fullLog",
				Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5)));
		assertThat(patch).as("the patch").hasStatusOk();
		assertThat(etagsOf(patch)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(patch)).as("the read form of the patch").isEqualTo(readForm);
		assertThat(readBy(owner, key, SECOND_ETAG)).as("the read after the patch").isEqualTo(readForm);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("patchesOfTheSettings")
	void patchGivesTheSettingsAfterThePatchWhenThePathIsOnTheSettings(String form, String settings, String patch,
			Map<String, Object> expected) {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withSettings(settings)));

		assertChanged(patch(owner, key, patch), owner, key, expected);
	}

	static Stream<Arguments> patchesOfTheSettings() {
		return Stream.of(
				arguments("an add of the first choice", "{}",
						"[ { \"op\": \"add\", \"path\": \"/settings/maxDurationSeconds\", \"value\": 60 } ]",
						Map.of("maxDurationSeconds", 60)),
				arguments("a remove of all settings", "{ \"timeZone\": \"UTC\", \"secondStart\": \"skip\" }",
						"[ { \"op\": \"remove\", \"path\": \"/settings\" } ]", Map.of()),
				arguments("a remove of the last choice of the full log", "{ \"fullLog\": { \"enabled\": true } }",
						"[ { \"op\": \"remove\", \"path\": \"/settings/fullLog/enabled\" } ]", Map.of()),
				arguments("a move in the settings", "{ \"fullLog\": { \"enabled\": true, \"keepFailed\": 6 } }",
						"[ { \"op\": \"move\", \"from\": \"/settings/fullLog/keepFailed\","
								+ " \"path\": \"/settings/fullLog/keepSuccessful\" } ]",
						Map.of("fullLog", Map.of("enabled", true, "keepSuccessful", 6))),
				arguments("a move of a 64-bit number to a 32-bit number",
						"{ \"maxDurationSeconds\": 5, \"fullLog\": { \"enabled\": true } }",
						"[ { \"op\": \"move\", \"from\": \"/settings/maxDurationSeconds\","
								+ " \"path\": \"/settings/fullLog/keepFailed\" } ]",
						Map.of("fullLog", Map.of("enabled", true, "keepFailed", 5))));
	}

	@Test
	void patchKeepsTheSettingsWhenThePathIsTheName() {
		LoggedInUser owner = aMember();
		String key = WorkflowRequests.keyOf(make(owner, WorkflowFixture.withEachSetting()));

		MvcTestResult patch = patch(owner, key, """
				[ { "op": "replace", "path": "/name", "value": "Sync orders" } ]
				""");

		assertChanged(patch, owner, key, EACH_SETTING);
		assertThat(WorkflowRequests.fieldsOf(patch)).containsEntry("name", "Sync orders");
	}

	/** The nodes of each request are correct, so the setting has the only error. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectSettings")
	void saveGivesTheErrorWithThePathOfTheSettingAndKeepsNothingWhenTheSettingIsIncorrect(String settings, String path,
			String code) {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withSettings(settings);
		LoggedInUser ownerOfAStoredWorkflow = aMember();
		String key = WorkflowRequests.keyOf(make(ownerOfAStoredWorkflow, withoutSettings()));
		Document before = StoredWorkflows.workflow(mongo, key);

		MvcTestResult make = make(owner, workflow);
		MvcTestResult change = change(ownerOfAStoredWorkflow, key, workflow);
		MvcTestResult patch = patch(ownerOfAStoredWorkflow, key,
				"[ { \"op\": \"replace\", \"path\": \"/settings\", \"value\": " + settings + " } ]");
		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow.toString());

		for (MvcTestResult save : List.of(make, change, patch)) {
			LoginRequests.assertProblem(save, HttpStatus.BAD_REQUEST, "invalid-workflow");
			assertOnlyError(save, path, code);
		}
		assertThat(check).as("the check").hasStatusOk();
		assertOnlyError(check, path, code);
		assertThat(WorkflowRequests.entriesOf(WorkflowRequests.list(mvc, owner.sessionJwt())))
			.as("the workflows after the refused make")
			.isEmpty();
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow after the refused changes")
			.isEqualTo(before);
	}

	static Stream<Arguments> incorrectSettings() {
		return Stream.of(arguments("{ \"timeZone\": \"+02:00\" }", "/settings/timeZone", "invalid-value"),
				arguments("{ \"colour\": \"red\" }", "/settings/colour", "unknown-field"),
				arguments("{ \"secondStart\": \"queue\" }", "/settings/secondStart", "invalid-value"),
				arguments("{ \"maxDurationSeconds\": 0 }", "/settings/maxDurationSeconds", "outside-limits"));
	}

	/** A correct workflow with 1 raw request and without the field {@code settings}. */
	private static ObjectNode withoutSettings() {
		ObjectNode workflow = WorkflowFixture.withEachSetting();
		workflow.remove(SETTINGS);
		return workflow;
	}

	/** The response of a save or of a check names 1 error, without an alias. */
	private static void assertOnlyError(MvcTestResult response, String path, String code) {
		assertThat(response).bodyJson()
			.extractingPath("$.errors")
			.asArray()
			.singleElement(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsOnlyKeys("path", "code", "message")
			.containsEntry("path", path)
			.containsEntry("code", code);
	}

	/** Core kept the change of a new workflow: the response and a read give the settings and the next revision number. */
	private void assertChanged(MvcTestResult change, LoggedInUser owner, String key, Map<String, Object> settings) {
		assertThat(change).as("the change").hasStatusOk();
		assertThat(etagsOf(change)).as("the header ETag").containsExactly(SECOND_ETAG);
		assertThat(WorkflowRequests.fieldsOf(change)).as("the read form of the change")
			.containsEntry(SETTINGS, settings);
		assertThat(readBy(owner, key, SECOND_ETAG)).as("the read after the change")
			.containsEntry(SETTINGS, settings);
	}

	private MvcTestResult make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString());
	}

	/** A {@code PUT} with the revision number of a new workflow. */
	private MvcTestResult change(LoggedInUser owner, String key, ObjectNode workflow) {
		return WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, workflow.toString());
	}

	/** A {@code PATCH} with the revision number of a new workflow. */
	private MvcTestResult patch(LoggedInUser owner, String key, String patch) {
		return WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, patch);
	}

	/** The read form of the workflow; the read must succeed with the header ETag. */
	private Map<String, Object> readBy(LoggedInUser reader, String key, String etag) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the workflow").hasStatusOk();
		assertThat(etagsOf(read)).as("the header ETag of the read").containsExactly(etag);
		return WorkflowRequests.fieldsOf(read);
	}

	private static List<String> etagsOf(MvcTestResult response) {
		return response.getResponse().getHeaders(HttpHeaders.ETAG);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

}
