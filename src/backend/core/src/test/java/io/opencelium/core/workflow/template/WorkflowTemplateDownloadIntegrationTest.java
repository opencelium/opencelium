package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowTemplateDownloadIntegrationTest {

	private static final String INVALID = "invalid-workflow-template";

	private static final String TEMPLATE_NOT_FOUND = "workflow-template-not-found";

	private static final String WORKFLOW_NOT_FOUND = "workflow-not-found";

	private static final String TOO_LARGE = "body-too-large";

	private static final String NAME = "Tickets to CMDB";

	private static final String FILE_NAME = "Tickets to CMDB.json";

	/// 10 MB, the largest template file.
	private static final int LARGEST_FILE_BYTES = 10_485_760;

	/// 5 MB, the largest body of the direct download.
	private static final int LARGEST_BODY_BYTES = 5_242_880;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateDownloadIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Test
	void fileGivesThePlacesAndTheDraftOfTheReadAndNoKeyWhenTheOwnerDownloadsIt() {
		LoggedInUser owner = aMember();
		String invoker = ConnectorRequests.uploadTheConnectorDesk(mvc, owner);
		String tickets = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Tickets Prod");
		String objects = ConnectorRequests.makeFromTheConnectorDesk(mvc, owner, invoker, "Objects Prod");
		String workflow = makeWorkflow(owner, WorkflowFixture.withEachNodeType(tickets, objects));
		ObjectNode body = WorkflowTemplateRequests.body(NAME, workflow)
			.put("description", "Makes a CI for each open ticket.");
		body.putObject("connectors").put(tickets, "ticketSystem");
		String key = WorkflowTemplateRequests
			.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body.toString()));

		MvcTestResult download = WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), key);

		Map<String, Object> file = WorkflowTemplateRequests.fileOf(download, FILE_NAME);
		assertThat(file).isEqualTo(Map.of("format", 1, "name", NAME, "description", "Makes a CI for each open ticket.",
				"connectors",
				Map.of("ticketSystem", Map.of("invoker", "Connector Desk"), "connector_1",
						Map.of("invoker", "Connector Desk")),
				"draft", draftOf(WorkflowFixture.withEachNodeType("ticketSystem", "connector_1"))));
		Map<String, Object> read = WorkflowRequests
			.fieldsOf(WorkflowTemplateRequests.read(mvc, owner.sessionJwt(), key));
		assertThat(file).as("the file and the read").containsEntry("connectors", read.get("connectors"))
			.containsEntry("draft", read.get("draft"));
		assertThat(download).bodyText()
			.as("the full file")
			.doesNotContain(tickets, objects, workflow, key, "Tickets Prod", "Objects Prod",
					LoginRequests.usernameOf(mongo, owner));
	}

	/// The database does not keep a key with `$` or a dot and a decimal as they are.
	@Test
	void eachDownloadGivesEachKeyAndEachDigitOfTheWorkflowWhenTheDatabaseKeepsThemInAnotherForm() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "query": { "$filter": "open" },
				    "body": { "$set": { "a.b": 1.50, "large": 3000000000, "exact": 0.1234567890123456789012345 },
				      "text": "Köln \\u20ac \\ud83d\\ude00", "list": [ null, {}, [] ] } } }
				""");
		((ObjectNode) workflow.get("draft")).putObject("layout").putObject("request_1").put("$x", 80);
		String workflowKey = makeWorkflow(owner, workflow);
		String key = WorkflowTemplateRequests.keyOf(make(owner, NAME, workflowKey));

		MvcTestResult file = WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), key);
		MvcTestResult direct = downloadDirectly(owner, NAME, workflowKey);

		for (MvcTestResult download : List.of(file, direct)) {
			assertThat(WorkflowTemplateRequests.fileOf(download, FILE_NAME)).containsEntry("draft", draftOf(workflow))
				.containsEntry("connectors", Map.of())
				.containsEntry("description", null);
		}
	}

	/// The name of the workflow template is in use, which only a make refuses.
	@Test
	void directDownloadGivesTheFileOfTheWorkflowTemplateAndKeepsNothingWhenItsNameIsInUse() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		ObjectNode body = WorkflowTemplateRequests
			.body(NAME, makeWorkflow(owner, WorkflowFixture.withEachNodeType(connector)))
			.put("description", "For each team.");
		body.putObject("connectors").put(connector, "ticketSystem");
		String key = WorkflowTemplateRequests
			.keyOf(WorkflowTemplateRequests.make(mvc, owner.sessionJwt(), body.toString()));
		List<Document> before = storedTemplates();

		MvcTestResult direct = WorkflowTemplateRequests.downloadDirectly(mvc, owner.sessionJwt(), body.toString());

		Map<String, Object> file = WorkflowTemplateRequests.fileOf(direct, FILE_NAME);
		assertThat(file).isEqualTo(WorkflowTemplateRequests
			.fileOf(WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), key), FILE_NAME))
			.containsEntry("connectors", Map.of("ticketSystem", Map.of("invoker", "Connector Desk")));
		assertThat(direct).bodyText().as("the full file").doesNotContain(connector);
		assertThat(storedTemplates()).as("the stored workflow templates").isEqualTo(before);
	}

	@Test
	void directDownloadGivesTheFileWithoutAnInvokerNameWhenTheSenderHasNoRoleAndOnlyViewOnTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String workflow = makeWorkflow(owner, WorkflowFixture.withEachNodeType(connector));
		shareWorkflow(owner, workflow, sender, "view");

		MvcTestResult download = downloadDirectly(sender, NAME, workflow);

		assertThat(WorkflowTemplateRequests.fileOf(download, FILE_NAME))
			.containsEntry("connectors", Map.of("connector_1", Collections.singletonMap("invoker", null)))
			.containsEntry("draft", draftOf(WorkflowFixture.withEachNodeType("connector_1")));
		assertThat(download).bodyText().as("the full file").doesNotContain(connector, workflow);
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender").isZero();
	}

	/// A header has only characters of ASCII, so the file name is in it in an encoded form.
	@Test
	void eachDownloadGivesACorrectHeaderWhenTheNameHasASlashAQuoteAndCharactersOutsideAscii() {
		LoggedInUser owner = aMember();
		String name = "Tickets/\"CMDB\" für Köln \uD83D\uDE00";
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		String key = WorkflowTemplateRequests.keyOf(make(owner, name, workflow));

		MvcTestResult file = WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), key);
		MvcTestResult direct = downloadDirectly(owner, name, workflow);

		for (MvcTestResult download : List.of(file, direct)) {
			assertThat(WorkflowTemplateRequests.fileOf(download, "Tickets__CMDB_ für Köln \uD83D\uDE00.json"))
				.containsEntry("name", name);
			assertThat(download.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).isASCII();
		}
	}

	@Test
	void fileGivesTheTemplateFileWhenTheTenantAdminDownloadsIt() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String key = makeTemplate(owner);

		MvcTestResult ofTheAdmin = WorkflowTemplateRequests.downloadFile(mvc, admin.sessionJwt(), key);

		assertThat(WorkflowTemplateRequests.fileOf(ofTheAdmin, FILE_NAME)).containsEntry("name", NAME)
			.containsEntry("draft", draftOf(WorkflowFixture.withASequence()));
	}

	@Test
	void fileGivesTheResponseOfAnUnknownKeyWhenTheSenderHasAccessOnlyToTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser other = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());
		shareWorkflow(owner, workflow, other, "admin");
		String key = WorkflowTemplateRequests.keyOf(make(owner, NAME, workflow));

		MvcTestResult withoutAccess = WorkflowTemplateRequests.downloadFile(mvc, other.sessionJwt(), key);

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, TEMPLATE_NOT_FOUND);
		assertThat(withoutAccess.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).isNull();
		mongo.getCollection(WorkflowTemplateRequests.COLLECTION).deleteOne(new Document("_id", key));
		MvcTestResult ofAnUnknownKey = WorkflowTemplateRequests.downloadFile(mvc, other.sessionJwt(), key);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, TEMPLATE_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	/// The self-host mode has only 1 tenant, so the test moves the stored workflow template to another one.
	@Test
	void fileGivesNotFoundToTheOwnerAndTheTenantAdminWhenTheWorkflowTemplateBelongsToAnotherTenant() {
		LoggedInUser owner = aMember();
		LoggedInUser admin = anAdmin();
		String key = makeTemplate(owner);
		WorkflowTemplateRequests.setField(mongo, key, "tenantId", "tenant-a");

		LoginRequests.assertProblem(WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), key),
				HttpStatus.NOT_FOUND, TEMPLATE_NOT_FOUND);
		LoginRequests.assertProblem(WorkflowTemplateRequests.downloadFile(mvc, admin.sessionJwt(), key),
				HttpStatus.NOT_FOUND, TEMPLATE_NOT_FOUND);
	}

	@Test
	void directDownloadGivesTheResponseOfAnUnknownWorkflowWhenTheSenderHasNoAccessToTheWorkflow() {
		LoggedInUser owner = aMember();
		LoggedInUser sender = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withASequence());

		MvcTestResult withoutAccess = downloadDirectly(sender, NAME, workflow);
		MvcTestResult ofAnUnknownKey = downloadDirectly(sender, NAME, "no-such-workflow");

		LoginRequests.assertProblem(withoutAccess, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		LoginRequests.assertProblem(ofAnUnknownKey, HttpStatus.NOT_FOUND, WORKFLOW_NOT_FOUND);
		assertThat(LoginRequests.bodyOf(withoutAccess)).as("the body").isEqualTo(LoginRequests.bodyOf(ofAnUnknownKey));
	}

	/// `CONNECTOR` is the key of the only connector of the workflow with the key `WORKFLOW`.
	@ParameterizedTest(name = "{1}: {2}")
	@MethodSource("incorrectBodies")
	void directDownloadNamesTheFieldWhenAFieldOfTheBodyIsIncorrect(String body, String path, String code) {
		LoggedInUser sender = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, sender);
		String workflow = makeWorkflow(sender, WorkflowFixture.withNode("getTickets_1", """
				{ "type": "operation", "connector": "%s", "method": "GET", "url": "{url}/tickets" }
				""".formatted(connector)));

		MvcTestResult download = WorkflowTemplateRequests.downloadDirectly(mvc, sender.sessionJwt(),
				body.replace("CONNECTOR", connector).replace("WORKFLOW", workflow));

		LoginRequests.assertProblem(download, HttpStatus.BAD_REQUEST, INVALID);
		List<Map<String, Object>> errors = JsonPath.read(LoginRequests.bodyOf(download), "$.errors");
		assertThat(errors).extracting(error -> error.get("path"), error -> error.get("code"))
			.containsExactly(tuple(path.replace("CONNECTOR", connector), code));
	}

	static Stream<Arguments> incorrectBodies() {
		return Stream.of(arguments("{ \"workflow\": \"WORKFLOW\" }", "/name", "missing-field"),
				arguments("{ \"name\": \"Tickets\" }", "/workflow", "missing-field"),
				arguments("{ \"name\": \"Tickets\", \"workflow\": \"WORKFLOW\", \"settings\": {} }", "/settings",
						"unknown-field"),
				arguments("{ \"name\": \"Tickets\", \"workflow\": \"WORKFLOW\", \"acceptWarnings\": \"true\" }",
						"/acceptWarnings", "wrong-type"),
				arguments("{ \"name\": \"Tickets\", \"workflow\": \"WORKFLOW\","
						+ " \"connectors\": { \"CONNECTOR\": \"ticket system\" } }", "/connectors/CONNECTOR",
						"invalid-place-name"));
	}

	@Test
	void directDownloadRefusesTheBodyWhenItIsNoJsonObjectOrHasAnotherMediaType() {
		LoggedInUser sender = aMember();
		String body = WorkflowTemplateRequests.body(NAME, makeWorkflow(sender, WorkflowFixture.withASequence()))
			.toString();

		LoginRequests.assertProblem(WorkflowTemplateRequests.downloadDirectly(mvc, sender.sessionJwt(), "[]"),
				HttpStatus.BAD_REQUEST, "invalid-workflow-body");
		LoginRequests.assertProblem(
				WorkflowTemplateRequests.downloadDirectly(mvc, sender.sessionJwt(), "text/plain", body),
				HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	/// Spaces after the JSON object fill the body. MockMvc adds no `Content-Length` to a request with
	/// `Transfer-Encoding`, so core knows the size of such a body only after the read.
	@ParameterizedTest(name = "with the header {0}")
	@ValueSource(strings = { HttpHeaders.CONTENT_LENGTH, HttpHeaders.TRANSFER_ENCODING })
	void directDownloadGivesStatus413OnlyWhenTheBodyIsLargerThan5Mb(String header) {
		LoggedInUser sender = aMember();
		String json = WorkflowTemplateRequests.body(NAME, makeWorkflow(sender, WorkflowFixture.withASequence()))
			.toString();
		String largest = json + " ".repeat(LARGEST_BODY_BYTES - json.length());

		MvcTestResult tooLarge = downloadWithHeader(sender, header, largest + " ");
		MvcTestResult notTooLarge = downloadWithHeader(sender, header, largest);

		LoginRequests.assertProblem(tooLarge, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
		assertThat(notTooLarge).as("the direct download with the largest body").hasStatusOk();
	}

	/// All parts of the template file without the text need less than 2,000 bytes.
	@Test
	void directDownloadGivesStatus413OnlyWhenTheTemplateFileIsLargerThan10Mb() {
		LoggedInUser owner = aMember();
		String workflow = WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), WorkflowFixture.withRequestBody("\"a\"")));
		StoredWorkflows.setField(mongo, workflow, "nodes.request_1.request.body",
				"x".repeat(LARGEST_FILE_BYTES - 2_000));
		MvcTestResult below = downloadDirectly(owner, NAME, workflow);
		StoredWorkflows.setField(mongo, workflow, "nodes.request_1.request.body", "x".repeat(LARGEST_FILE_BYTES));
		MvcTestResult above = downloadDirectly(owner, NAME, workflow);

		assertThat(below).as("the direct download below the limit").hasStatusOk();
		LoginRequests.assertProblem(above, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser anAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private String makeTemplate(LoggedInUser owner) {
		return WorkflowTemplateRequests
			.keyOf(make(owner, NAME, makeWorkflow(owner, WorkflowFixture.withASequence())));
	}

	private MvcTestResult make(LoggedInUser sender, String name, String workflow) {
		return WorkflowTemplateRequests.make(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.body(name, workflow).toString());
	}

	private MvcTestResult downloadDirectly(LoggedInUser sender, String name, String workflow) {
		return WorkflowTemplateRequests.downloadDirectly(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.body(name, workflow).toString());
	}

	private MvcTestResult downloadWithHeader(LoggedInUser sender, String header, String body) {
		return mvc.post()
			.uri(WorkflowTemplateRequests.DIRECT_DOWNLOAD_PATH)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sender.sessionJwt())
			.header(header, HttpHeaders.CONTENT_LENGTH.equals(header) ? body.length() : "chunked")
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)
			.exchange();
	}

	private void shareWorkflow(LoggedInUser owner, String workflow, LoggedInUser user, String level) {
		assertThat(WorkflowRequests.share(mvc, owner.sessionJwt(), workflow,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, user), level)))
			.as("the share of the workflow")
			.hasStatusOk();
	}

	private List<Document> storedTemplates() {
		return mongo.getCollection(WorkflowTemplateRequests.COLLECTION).find().into(new ArrayList<>());
	}

	private static Object draftOf(ObjectNode workflow) {
		return WorkflowRequests.fieldsOf(workflow.toString()).get("draft");
	}

}
