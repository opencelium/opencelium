package io.opencelium.core.workflow.edit;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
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
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.GlobalVariableRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.StoredGlobalVariables.userEntry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The settings of a workflow for an OpenCelium user who is not its owner. The access level {@code edit} permits a change
 * of the settings with {@code PUT} and {@code PATCH}. A change of only the settings sends no data of a connector to a
 * new address, so the sender does not need {@code execute} on the connectors and the global variables of the workflow:
 * core keeps the change and gives a warning for each such node. An access level below {@code edit} gives 403 and
 * {@code access-denied}, and {@code view} is sufficient for the read of the settings.
 * <p>
 * The tests write the ACL entries of a workflow directly into its document. The OpenCelium users have the role
 * {@code MEMBER}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class SharedWorkflowSettingsIntegrationTest {

	/** The header {@code ETag} of a new workflow. */
	private static final String FIRST_ETAG = "\"1\"";

	private static final String SETTINGS = "settings";

	/** The settings of {@link WorkflowFixture#withEachSetting()}. */
	private static final Map<String, Object> EACH_SETTING = Map.of("timeZone", "Europe/Berlin", "maxDurationSeconds",
			600, "secondStart", "parallel", "fullLog",
			Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5));

	/** The settings of {@link WorkflowFixture#withEachSetting()} after the change of each test. */
	private static final Map<String, Object> WITH_THE_NEW_TIME_ZONE = Map.of("timeZone", "Asia/Tashkent",
			"maxDurationSeconds", 600, "secondStart", "parallel", "fullLog",
			Map.of("enabled", true, "keepSuccessful", 4, "keepFailed", 5));

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SharedWorkflowSettingsIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@ParameterizedTest
	@EnumSource
	void changeOfTheSettingsGivesStatus200AndTheOwnerReadsThemWhenTheLevelOfTheSenderIsEdit(Method method) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		ObjectNode workflow = WorkflowFixture.withEachSetting();
		String key = make(owner, workflow);
		setLevel(key, editor, "edit");

		MvcTestResult change = method.changeTheTimeZone(mvc, editor, key, workflow);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).as("the read form of the change")
			.containsEntry(SETTINGS, WITH_THE_NEW_TIME_ZONE)
			.containsEntry("access", "edit")
			.containsEntry("owner", LoginRequests.usernameOf(mongo, owner));
		assertThat(readBy(owner, key)).as("the read of the owner").containsEntry(SETTINGS, WITH_THE_NEW_TIME_ZONE);
	}

	/** The sender has no access level on the connector and on the global variable of the owner. */
	@ParameterizedTest
	@EnumSource
	void changeOfTheSettingsGivesStatus200WithAWarningAtEachNodeWhenTheSenderHasNoExecuteOnTheConnector(Method method) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aMember();
		ObjectNode workflow = withAConnectorAndAGlobalVariable(owner);
		String key = make(owner, workflow);
		setLevel(key, editor, "edit");

		MvcTestResult change = method.changeTheTimeZone(mvc, editor, key, workflow);

		assertThat(change).as("the change").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(change)).as("the read form of the change")
			.containsEntry(SETTINGS, WITH_THE_NEW_TIME_ZONE);
		assertThat(warningsOf(change)).as("the warnings of the sender")
			.containsExactlyInAnyOrder(
					tuple("getTickets_1", "/draft/nodes/getTickets_1/connector", "connector-not-usable"),
					tuple("sendReport_1", "/draft/nodes/sendReport_1/request/body", "global-variable-not-usable"));
		assertThat(readBy(owner, key)).as("the read of the owner")
			.containsEntry(SETTINGS, WITH_THE_NEW_TIME_ZONE)
			.containsEntry("warnings", List.of());
	}

	/** With the access level {@code edit}, core keeps the same change, so only the access level refuses it before. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute" })
	void changeOfTheSettingsGivesAccessDeniedAndKeepsNothingWhenTheLevelIsBelowEdit(String level) {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		ObjectNode workflow = WorkflowFixture.withEachSetting();
		String key = make(owner, workflow);
		setLevel(key, sender, level);
		Document before = StoredWorkflows.workflow(mongo, key);

		for (Method method : Method.values()) {
			LoginRequests.assertProblem(method.changeTheTimeZone(mvc, sender, key, workflow), HttpStatus.FORBIDDEN,
					"access-denied");
		}

		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow after the refused changes")
			.isEqualTo(before);
		setLevel(key, sender, "edit");
		assertThat(Method.PATCH.changeTheTimeZone(mvc, sender, key, workflow)).as("the change with edit").hasStatusOk();
	}

	@Test
	void readGivesTheSettingsWhenTheLevelOfTheReaderIsView() {
		LoggedInUser reader = aMember();
		String key = make(aMember(), WorkflowFixture.withEachSetting());
		setLevel(key, reader, "view");

		assertThat(readBy(reader, key)).containsEntry("access", "view").containsEntry(SETTINGS, EACH_SETTING);
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** Gives the workflow exactly 1 ACL entry, with the access level of the user. */
	private void setLevel(String key, LoggedInUser user, String level) {
		StoredWorkflows.setField(mongo, key, "acl", List.of(userEntry(user, level)));
	}

	/** The fields of the read form for the reader, who must have access. */
	private Map<String, Object> readBy(LoggedInUser reader, String key) {
		MvcTestResult read = WorkflowRequests.read(mvc, reader.sessionJwt(), key);
		assertThat(read).as("the read of the workflow").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	/** Each warning of the response: the alias, the JSON Pointer and the code. */
	private static List<Tuple> warningsOf(MvcTestResult response) {
		return ((List<?>) WorkflowRequests.fieldsOf(response).get("warnings")).stream()
			.map(entry -> (Map<?, ?>) entry)
			.map(entry -> tuple(entry.get("alias"), entry.get("path"), entry.get("code")))
			.toList();
	}

	/**
	 * A correct workflow with each setting: a connector operation with a new connector of the owner, and a raw request
	 * that names a new global variable of the owner.
	 */
	private ObjectNode withAConnectorAndAGlobalVariable(LoggedInUser owner) {
		String variable = GlobalVariableRequests.aName();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.body(variable, "5").toString()));
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", """
				{ "type": "operation", "connector": "KEY", "method": "GET", "url": "{url}/tickets" }
				""".replace("KEY", ConnectorRequests.makeWithANewInvoker(mvc, owner)));
		nodes.put("sendReport_1", """
				{ "type": "request", "method": "POST", "url": "https://mail.example.com/reports",
				  "request": { "body": "{#global.NAME}" } }
				""".replace("NAME", variable));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		workflow.set(SETTINGS, WorkflowFixture.withEachSetting().get(SETTINGS));
		return workflow;
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** The 2 endpoints of a change of a workflow. Each change has the revision number of a new workflow. */
	enum Method {

		PUT {

			@Override
			MvcTestResult changeTheTimeZone(MockMvcTester mvc, LoggedInUser sender, String key, ObjectNode workflow) {
				ObjectNode changed = workflow.deepCopy();
				((ObjectNode) changed.get(SETTINGS)).put("timeZone", "Asia/Tashkent");
				return WorkflowRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, changed.toString());
			}

		},

		PATCH {

			@Override
			MvcTestResult changeTheTimeZone(MockMvcTester mvc, LoggedInUser sender, String key, ObjectNode workflow) {
				return WorkflowRequests.patch(mvc, sender.sessionJwt(), key, FIRST_ETAG, """
						[ { "op": "replace", "path": "/settings/timeZone", "value": "Asia/Tashkent" } ]
						""");
			}

		};

		/**
		 * Changes only the time zone of the settings.
		 *
		 * @param workflow the stored workflow, as the owner sent it
		 */
		abstract MvcTestResult changeTheTimeZone(MockMvcTester mvc, LoggedInUser sender, String key,
				ObjectNode workflow);

	}

}
