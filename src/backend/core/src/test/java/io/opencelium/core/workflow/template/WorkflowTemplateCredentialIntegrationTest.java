package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
import io.opencelium.core.testsupport.GlobalVariableRequests;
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

@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkflowTemplateCredentialIntegrationTest {

	private static final String INVALID = "invalid-workflow-template";

	private static final String POSSIBLE_CREDENTIAL = "possible-credential";

	private static final String NAME = "Tickets to CMDB";

	private static final String FILE_NAME = "Tickets to CMDB.json";

	private static final Tuple OF_THE_HEADER = tuple("request_1", "/draft/nodes/request_1/request/header/X-Api-Key",
			POSSIBLE_CREDENTIAL);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowTemplateCredentialIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final String typedValue = "Typed-" + UUID.randomUUID();

	@Test
	void makeAndReadNameTheHeaderAndNotItsValueWhenTheValueIsTyped() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, withHeader(typedValue));

		MvcTestResult make = make(owner, workflow);
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, owner.sessionJwt(),
				WorkflowTemplateRequests.keyOf(make));

		assertThat(read).as("the read").hasStatusOk();
		assertNamesOnly(OF_THE_HEADER, make);
		assertNamesOnly(OF_THE_HEADER, read);
	}

	/// The empty loop gives a warning at a save of the workflow.
	@Test
	void makeNamesOnlyTheTypedValueWhenAnotherHeaderHasAReferenceAndASaveGivesAWarning() {
		LoggedInUser owner = aMember();
		String variable = GlobalVariableRequests.makeWithANewName(mvc, owner, "\"abc\"");
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", request("{#global." + variable + "}"));
		nodes.put("request_1", request(typedValue));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#request_1.rs.body.$.result[*]}\" }");

		MvcTestResult make = make(owner, makeWorkflow(owner, WorkflowFixture.withNodes(nodes)));

		WorkflowTemplateRequests.keyOf(make);
		assertNamesOnly(OF_THE_HEADER, make);
	}

	@Test
	void directDownloadNamesTheHeaderAndNotItsValueWhenTheBodyDoesNotAcceptTheWarnings() {
		LoggedInUser owner = aMember();
		ObjectNode body = WorkflowTemplateRequests.body(NAME, makeWorkflow(owner, withHeader(typedValue)));

		MvcTestResult withoutTheField = downloadDirectly(owner, body);
		MvcTestResult withFalse = downloadDirectly(owner, body.put("acceptWarnings", false));

		for (MvcTestResult download : List.of(withoutTheField, withFalse)) {
			LoginRequests.assertProblem(download, HttpStatus.BAD_REQUEST, POSSIBLE_CREDENTIAL);
			assertNamesOnly(OF_THE_HEADER, download);
			assertThat(download).bodyText().as("the full response").doesNotContain(typedValue);
		}
		assertThat(WorkflowTemplateRequests.countOf(mongo, owner)).as("the workflow templates of the owner").isZero();
	}

	@Test
	void makeAndDirectDownloadNameTheInputAndNotItsValueWhenAScriptInputIsTyped() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, WorkflowFixture.withNode("script_1", """
				{ "type": "script", "code": "return apiKey;", "inputs": { "apiKey": "%s" } }
				""".formatted(typedValue)));
		Tuple ofTheInput = tuple("script_1", "/draft/nodes/script_1/inputs/apiKey", POSSIBLE_CREDENTIAL);

		MvcTestResult make = make(owner, workflow);
		MvcTestResult download = downloadDirectly(owner, WorkflowTemplateRequests.body(NAME, workflow));

		WorkflowTemplateRequests.keyOf(make);
		assertNamesOnly(ofTheInput, make);
		LoginRequests.assertProblem(download, HttpStatus.BAD_REQUEST, POSSIBLE_CREDENTIAL);
		assertNamesOnly(ofTheInput, download);
		assertThat(download).bodyText().as("the full response").doesNotContain(typedValue);
	}

	@Test
	void directDownloadGivesTheFileWithTheTypedValueWhenTheBodyAcceptsTheWarnings() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = withHeader(typedValue);
		ObjectNode body = WorkflowTemplateRequests.body(NAME, makeWorkflow(owner, workflow)).put("acceptWarnings", true);

		MvcTestResult download = downloadDirectly(owner, body);

		assertThat(WorkflowTemplateRequests.fileOf(download, FILE_NAME))
			.containsOnlyKeys("format", "name", "description", "connectors", "draft")
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow.toString()).get("draft"));
	}

	@Test
	void directDownloadGivesTheFileWithoutAcceptWarningsWhenTheValueHasAReference() {
		LoggedInUser owner = aMember();
		String variable = GlobalVariableRequests.makeWithANewName(mvc, owner, "\"abc\"");
		String workflow = makeWorkflow(owner, withHeader("{#global." + variable + "}"));

		MvcTestResult download = downloadDirectly(owner, WorkflowTemplateRequests.body(NAME, workflow));

		assertThat(WorkflowTemplateRequests.fileOf(download, FILE_NAME)).containsEntry("format", 1);
	}

	/// The download of the file of a workflow template refuses no typed value, because the make gave the warning.
	@Test
	void fileGivesTheTypedValueWhenTheWorkflowTemplateHasAWarning() {
		LoggedInUser owner = aMember();
		ObjectNode workflow = withHeader(typedValue);
		String key = WorkflowTemplateRequests.keyOf(make(owner, makeWorkflow(owner, workflow)));

		MvcTestResult download = WorkflowTemplateRequests.downloadFile(mvc, owner.sessionJwt(), key);

		assertThat(WorkflowTemplateRequests.fileOf(download, FILE_NAME)).containsEntry("draft",
				WorkflowRequests.fieldsOf(workflow.toString()).get("draft"));
	}

	/// No save keeps such a workflow, but a rule of a later version can refuse a workflow of today.
	@Test
	void directDownloadGivesOnlyTheErrorsWhenTheContentHasAnErrorAndATypedValue() {
		LoggedInUser owner = aMember();
		String workflow = makeWorkflow(owner, withHeader(typedValue));
		StoredWorkflows.removeField(mongo, workflow, "nodes.request_1.url");
		ObjectNode body = WorkflowTemplateRequests.body(NAME, workflow);

		MvcTestResult withoutTheField = downloadDirectly(owner, body);
		MvcTestResult withTrue = downloadDirectly(owner, body.put("acceptWarnings", true));

		for (MvcTestResult download : List.of(withoutTheField, withTrue)) {
			LoginRequests.assertProblem(download, HttpStatus.BAD_REQUEST, INVALID);
			assertThat(entriesOf(download, "errors"))
				.containsExactly(tuple("request_1", "/draft/nodes/request_1/url", "missing-field"));
			assertThat(entriesOf(download, "warnings")).as("the warnings").isEmpty();
		}
	}

	@Test
	void directDownloadGivesOnlyTheErrorWhenTheBodyNamesAnUnknownConnectorAndAValueIsTyped() {
		LoggedInUser owner = aMember();
		ObjectNode body = WorkflowTemplateRequests.body(NAME, makeWorkflow(owner, withHeader(typedValue)));
		body.putObject("connectors").put("no-such-connector", "ticketSystem");

		MvcTestResult download = downloadDirectly(owner, body);

		LoginRequests.assertProblem(download, HttpStatus.BAD_REQUEST, INVALID);
		assertThat(entriesOf(download, "errors"))
			.containsExactly(tuple(null, "/connectors/no-such-connector", "unknown-connector"));
		assertThat(entriesOf(download, "warnings")).as("the warnings").isEmpty();
	}

	private void assertNamesOnly(Tuple warning, MvcTestResult response) {
		assertThat(entriesOf(response, "warnings")).as("the warnings").containsExactly(warning);
		assertThat(JsonPath.<List<String>>read(LoginRequests.bodyOf(response), "$.warnings[*].message"))
			.as("the message of the warning")
			.singleElement()
			.satisfies(message -> assertThat(message).isNotBlank().doesNotContain(typedValue));
	}

	private static List<Tuple> entriesOf(MvcTestResult response, String field) {
		List<Map<String, Object>> entries = JsonPath.read(LoginRequests.bodyOf(response), "$." + field);
		return entries.stream().map(entry -> tuple(entry.get("alias"), entry.get("path"), entry.get("code"))).toList();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String makeWorkflow(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private MvcTestResult make(LoggedInUser sender, String workflow) {
		return WorkflowTemplateRequests.make(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.body(NAME, workflow).toString());
	}

	private MvcTestResult downloadDirectly(LoggedInUser sender, ObjectNode body) {
		return WorkflowTemplateRequests.downloadDirectly(mvc, sender.sessionJwt(), body.toString());
	}

	private static ObjectNode withHeader(String value) {
		return WorkflowFixture.withNode("request_1", request(value));
	}

	private static String request(String apiKey) {
		return """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
				  "request": { "header": { "X-Api-Key": "%s" } } }
				""".formatted(apiKey);
	}

}
