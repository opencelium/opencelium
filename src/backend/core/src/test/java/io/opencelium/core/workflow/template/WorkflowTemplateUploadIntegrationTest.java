package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowTemplateUploadIntegrationTest {

	private static final String NAME = "Tickets to CMDB";

	private static final String FILE_NAME = "Tickets to CMDB.json";

	private static final String DESCRIPTION = "Makes a CI for each open ticket.";

	private static final Map<String, Object> OPEN_PLACE = Map.of("alias", "request_1", "path",
			"/draft/nodes/request_1/request/body/team", "code", "stop-script", "cause", "unknown-source", "message",
			"The old file does not tell correctly which step or field gives the value.", "repair",
			"Enter the reference to the node and its field.");

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateUploadIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/// The 2 users have a workflow template with the same name at the end: a name is unique only for its owner.
	@Test
	void uploadGivesCreatedWithThePlacesAndTheDraftOfTheFileWhenAnotherUserDownloadedIt() {
		LoggedInUser first = aMember();
		LoggedInUser sender = aMember();
		String keyOfTheFirst = makeATemplateWith2Places(first);
		String file = LoginRequests
			.bodyOf(WorkflowTemplateRequests.downloadFile(mvc, first.sessionJwt(), keyOfTheFirst));

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file);

		String key = WorkflowTemplateRequests.keyOf(upload);
		assertThat(key).as("the template key").isNotEqualTo(keyOfTheFirst);
		assertThat(upload).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(upload.getResponse().getHeaders(HttpHeaders.ETAG)).as("the header ETag").containsExactly("\"1\"");
		assertThat(WorkflowRequests.fieldsOf(upload)).isEqualTo(Map.of("key", key, "name", NAME, "description",
				DESCRIPTION, "owner", LoginRequests.usernameOf(mongo, sender), "access", "admin", "connectors",
				Map.of("ticketSystem", Map.of("invoker", "Connector Desk"), "connector_1",
						Map.of("invoker", "Connector Desk")),
				"globalVariables", List.of(), "draft",
				draftOf(WorkflowFixture.withEachNodeType("ticketSystem", "connector_1")), "warnings", List.of()));
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(), key);
		assertThat(read).as("the read of the new workflow template").hasStatusOk();
		assertThat(WorkflowRequests.fieldsOf(read)).as("the read of the new workflow template")
			.isEqualTo(WorkflowRequests.fieldsOf(upload));
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isEqualTo(1);
		assertThat(WorkflowTemplateRequests.countOf(mongo, first)).as("those of the first user").isEqualTo(1);
	}

	@Test
	void useGivesAWorkflowWithTheConnectorsOfTheSenderWhenTheWorkflowTemplateComesFromAnUpload() {
		LoggedInUser first = aMember();
		LoggedInUser sender = aMember();
		String file = LoginRequests.bodyOf(WorkflowTemplateRequests.downloadFile(mvc, first.sessionJwt(),
				makeATemplateWith2Places(first)));
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, sender);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, sender, invoker, "Tickets Berlin");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, sender, invoker, "Objects Berlin");

		String key = WorkflowTemplateRequests
			.keyOf(WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file));
		MvcTestResult use = WorkflowTemplateRequests.use(mvc, sender.sessionJwt(), key, WorkflowTemplateRequests
			.useBody("Tickets Berlin", Map.of("ticketSystem", tickets, "connector_1", objects))
			.toString());

		WorkflowRequests.keyOf(use);
		assertThat(WorkflowRequests.fieldsOf(use)).containsEntry("owner", LoginRequests.usernameOf(mongo, sender))
			.containsEntry("description", DESCRIPTION)
			.containsEntry("draft", draftOf(WorkflowFixture.withEachNodeType(tickets, objects)));
	}

	/// The database does not keep a key with `$` or a dot and a decimal as they are, and it changes a number with more
	/// than 34 digits.
	@Test
	void downloadGivesTheUploadedFileAgainWhenTheDatabaseKeepsItsKeysAndNumbersInAnotherForm() {
		LoggedInUser sender = aMember();
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "query": { "$filter": "open" },
				    "body": { "$set": { "a.b": 1.50, "_class": 3000000000, "%x": 1E+3 },
				      "exact": 0.1234567890123456789012345678901234, "large": 1234567890123456789012345678901234,
				      "text": "Köln \\u20ac \\ud83d\\ude00", "list": [ null, {}, [], "" ] } } }
				""");
		((ObjectNode) workflow.get("draft")).putObject("layout").putObject("request_1").put("$x", 80);
		ObjectNode file = WorkflowTemplateRequests.file(NAME, Map.of(), workflow).put("description", "Für Köln \u20ac");

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file.toString());

		String key = WorkflowTemplateRequests.keyOf(upload);
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("draft", draftOf(workflow));
		assertThat(WorkflowTemplateRequests
			.fileOf(WorkflowTemplateRequests.downloadFile(mvc, sender.sessionJwt(), key), FILE_NAME))
			.isEqualTo(WorkflowRequests.fieldsOf(file.toString()));
	}

	/// The invoker, the item `team` and the global variable exist only in the installation of the download.
	@Test
	void uploadGivesCreatedWithTheInvokerNamesOfTheFileWhenTheSenderHasNoInvokerAndNoGlobalVariableOfIt() {
		LoggedInUser sender = aMember();
		String variable = GlobalVariableRequests.aName();
		ObjectNode workflow = WorkflowFixture.withEachNodeType("ticketSystem", "connector_1");
		WorkflowFixture.setRequestBody(workflow, "createCI_1",
				"{ \"team\": { \"$oc_expr\": \"{team} orElse {#global.%s}\" } }".formatted(variable));
		Map<String, String> invokersByPlace = new LinkedHashMap<>();
		invokersByPlace.put("ticketSystem", "Jira of another company");
		invokersByPlace.put("connector_1", null);

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.file(NAME, invokersByPlace, workflow).toString());

		WorkflowTemplateRequests.keyOf(upload);
		Map<String, Object> withoutAnInvoker = new LinkedHashMap<>();
		withoutAnInvoker.put("invoker", null);
		assertThat(WorkflowRequests.fieldsOf(upload))
			.containsEntry("connectors",
					Map.of("ticketSystem", Map.of("invoker", "Jira of another company"), "connector_1", withoutAnInvoker))
			.containsEntry("globalVariables", List.of(variable))
			.containsEntry("warnings", List.of());
	}

	@Test
	void uploadGivesCreatedWithNullInTheDescriptionWhenTheFileHasNoDescription() {
		LoggedInUser sender = aMember();
		ObjectNode file = WorkflowTemplateRequests.file(NAME, Map.of(), WorkflowFixture.withASequence());
		file.remove("description");

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file.toString());

		WorkflowTemplateRequests.keyOf(upload);
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("description", null)
			.containsEntry("draft", draftOf(WorkflowFixture.withASequence()));
	}

	/// The empty loop gives a warning at a save of a workflow.
	@Test
	void uploadNamesOnlyTheHeaderAndNotItsValueWhenAValueIsTypedAndASaveGivesAWarning() {
		LoggedInUser sender = aMember();
		String typedValue = "Typed-" + UUID.randomUUID();
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
				  "request": { "header": { "X-Api-Key": "%s" } } }
				""".formatted(typedValue));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#request_1.rs.body.$.result[*]}\" }");

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.file(NAME, Map.of(), WorkflowFixture.withNodes(nodes)).toString());

		WorkflowTemplateRequests.keyOf(upload);
		List<Map<String, Object>> warnings = JsonPath.read(LoginRequests.bodyOf(upload), "$.warnings");
		assertThat(warnings).singleElement()
			.satisfies(warning -> assertThat(warning).containsEntry("alias", "request_1")
				.containsEntry("path", "/draft/nodes/request_1/request/header/X-Api-Key")
				.containsEntry("code", "possible-credential")
				.hasEntrySatisfying("message",
						message -> assertThat((String) message).isNotBlank().doesNotContain(typedValue)));
	}

	/// A warning of a typed credential stops a direct download, and an open place must not stop it.
	@Test
	void uploadNamesTheOpenPlaceWhenAnotherUserDownloadedTheFileFromAWorkflowWithAStopScript() {
		LoggedInUser first = aMember();
		LoggedInUser sender = aMember();
		String workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, first.sessionJwt(), withAnOpenPlace().toString()));
		MvcTestResult download = WorkflowTemplateRequests.downloadDirectly(mvc, first.sessionJwt(),
				WorkflowTemplateRequests.body(NAME, workflow).toString());
		assertThat(download).as("the direct download").hasStatusOk();

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), LoginRequests.bodyOf(download));

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.keyOf(upload));
		assertThat(warningsOf(upload)).as("the warnings of the upload").containsExactly(OPEN_PLACE);
		assertThat(warningsOf(read)).as("the warnings of the read").containsExactly(OPEN_PLACE);
	}

	@Test
	void uploadNamesTheOpenPlaceAgainWhenTheSenderUploadsTheDownloadedFileWithAnotherName() {
		LoggedInUser sender = aMember();
		String key = WorkflowTemplateRequests.keyOf(WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.file(NAME, Map.of(), withAnOpenPlace()).toString()));
		String file = LoginRequests.bodyOf(WorkflowTemplateRequests.downloadFile(mvc, sender.sessionJwt(), key));

		MvcTestResult upload = WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(),
				file.replace(NAME, "Tickets to CMDB again"));

		assertThat(WorkflowTemplateRequests.keyOf(upload)).as("the new template key").isNotEqualTo(key);
		assertThat(warningsOf(upload)).containsExactly(OPEN_PLACE);
	}

	private static ObjectNode withAnOpenPlace() {
		return WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "title": "New", "team": %s } } }
				""".formatted(StopScripts.inAField(StopScripts.lastLine("unknown-source"))));
	}

	private static List<Map<String, Object>> warningsOf(MvcTestResult template) {
		return JsonPath.read(LoginRequests.bodyOf(template), "$.warnings");
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String makeATemplateWith2Places(LoggedInUser owner) {
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Tickets Prod");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Objects Prod");
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
				WorkflowFixture.withEachNodeType(tickets, objects).toString()));
		ObjectNode body = WorkflowTemplateRequests.body(NAME, workflow).put("description", DESCRIPTION);
		body.putObject("connectors").put(tickets, "ticketSystem");
		return WorkflowTemplateRequests
			.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body.toString()));
	}

	private static Object draftOf(ObjectNode workflow) {
		return WorkflowRequests.fieldsOf(workflow.toString()).get("draft");
	}

}
