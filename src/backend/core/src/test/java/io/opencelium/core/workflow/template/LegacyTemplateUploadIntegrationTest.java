package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.WorkflowTemplateRequests;
import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@MongoIntegrationTest
@AutoConfigureMockMvc
class LegacyTemplateUploadIntegrationTest {

	@AutoClose
	private static final QuickJsScriptEngine QUICK_JS = new QuickJsScriptEngine();

	/// Each code gets the result of the real script engine, and a test can count the checks.
	private static final FakeScriptEngine SCRIPT_ENGINE = FakeScriptEngine
		.thatGives(code -> QUICK_JS.check(code, List.of(), WaitBudget.withoutALimit()));

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LegacyTemplateUploadIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	ScriptEngine scriptEngine;

	static ScriptEngine scriptEngine() {
		return SCRIPT_ENGINE;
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
	void uploadGivesCreatedAndTheDownloadATemplateFileOfFormat1WhenTheFileIsOld() {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender, OldTemplateFiles.correct());

		String key = WorkflowTemplateRequests.keyOf(upload);
		Map<String, Object> made = WorkflowRequests.fieldsOf(upload);
		assertThat(made).containsEntry("name", "Tickets to CMDB")
			.containsEntry("description", "Makes a CI for each open ticket.")
			.containsEntry("access", "admin")
			.containsEntry("connectors", Map.of("connector_1", Map.of("invoker", "Service Desk"), "connector_2",
					Map.of("invoker", "CMDB")));
		assertThat(nodesOf(made)).containsKeys("tickets_read_1", "if_1", "cmdb_objects_create_1", "loop_1",
				"tickets_read_2", "notify_1");
		assertThat((List<?>) made.get("warnings")).as("the warnings").isNotEmpty();
		assertThat(WorkflowTemplateRequests
			.fileOf(WorkflowTemplateRequests.downloadFile(mvc, sender.sessionJwt(), key), "Tickets to CMDB.json"))
			.isEqualTo(Map.of("format", 1, "name", "Tickets to CMDB", "description", "Makes a CI for each open ticket.",
					"connectors", made.get("connectors"), "draft", made.get("draft")));
	}

	@Test
	void uploadGivesNameInUseAndKeeps1WorkflowTemplateWhenTheSenderHasTheNameInOtherCase() {
		LoggedInUser sender = aMember();
		WorkflowTemplateRequests.keyOf(upload(sender, OldTemplateFiles.correct()));

		MvcTestResult second = upload(sender, OldTemplateFiles.correct().put("name", "TICKETS TO cmdb"));

		LoginRequests.assertProblem(second, HttpStatus.CONFLICT, "workflow-template-name-in-use");
		assertKeeps(1, sender);
	}

	@Test
	void uploadNamesTheIndexAndKeepsNothingWhenAnIndexOccurs2Times() {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender, OldTemplateFiles.withSteps(OldTemplateFiles.method("0", "tickets.read"),
				OldTemplateFiles.condition("1"), OldTemplateFiles.method("1", "tickets.make")));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invalid-old-template");
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("index", "1");
		assertKeeps(0, sender);
	}

	@Test
	void uploadGivesAnErrorWithoutAnIndexAndKeepsNothingWhenAFieldBindingNamesNoKnownMethod() {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender, OldTemplateFiles.withFieldBindings(OldTemplateFiles.correct(),
				OldTemplateFiles.fieldBinding("#0000AA", "body.$.limit")));

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invalid-old-template");
		assertThat(WorkflowRequests.fieldsOf(upload)).containsEntry("index", null);
		assertKeeps(0, sender);
	}

	@Test
	void uploadKeepsAndShowsNoPartOfTheCredentialWhenTheHeaderAuthorizationHasATypedOne() {
		LoggedInUser sender = aMember();
		String credential = "Typed" + UUID.randomUUID().toString().replace("-", "");
		ObjectNode method = OldTemplateFiles.withHeader(OldTemplateFiles.method("0", "tickets.read"),
				"{ \"X-Kind\": \"a\", \"Authorization\": \"Basic " + credential + "\" }");

		MvcTestResult upload = upload(sender, OldTemplateFiles.withSteps(method));

		String key = WorkflowTemplateRequests.keyOf(upload);
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(), key);
		MvcTestResult download = WorkflowTemplateRequests.downloadFile(mvc, sender.sessionJwt(), key);
		assertThat(upload).bodyText().as("the response of the upload").doesNotContain(credential);
		assertThat(read).hasStatusOk().bodyText().as("the read").doesNotContain(credential);
		assertThat(download).hasStatusOk().bodyText().as("the download").doesNotContain(credential);
		assertThat(WorkflowTemplateRequests.stored(mongo, key).toJson()).as("the stored workflow template")
			.doesNotContain(credential);
		List<String> order = JsonPath.read(LoginRequests.bodyOf(download), "$.draft.order[*].alias");
		assertThat(order).as("the order of the download").containsExactly("script_1", "tickets_read_1");
		assertThat(download).bodyJson().extractingPath("$.draft.nodes.tickets_read_1.request.header")
			.isEqualTo(Map.of("X-Kind", "a"));
		assertThat(warningsOf(upload))
			.containsExactly(tuple("script_1", "/draft/nodes/script_1", "stop-script"));
		assertThat(warningsOf(read)).as("the warnings of a read").isEmpty();
	}

	@Test
	void uploadGivesPartRemovedBeforeTheWarningOfATypedCredentialWhenTheQueryHasAPagingValue() {
		LoggedInUser sender = aMember();
		ObjectNode method = OldTemplateFiles.withHeader(OldTemplateFiles.withEndpoint(
				OldTemplateFiles.method("0", "tickets.read"), "{url}/tickets?state=open&offset=@{offset}"),
				"{ \"X-Api-Key\": \"abc\" }");

		MvcTestResult upload = upload(sender, OldTemplateFiles.withSteps(method));

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.keyOf(upload));
		String request = "/draft/nodes/tickets_read_1/request";
		assertThat(warningsOf(upload)).as("the warnings of the upload")
			.containsExactly(tuple("tickets_read_1", request + "/query/offset", "part-removed"),
					tuple("tickets_read_1", request + "/header/X-Api-Key", "possible-credential"));
		assertThat(warningsOf(read)).as("the warnings of a read")
			.containsExactly(tuple("tickets_read_1", request + "/header/X-Api-Key", "possible-credential"));
		assertThat(read).bodyJson().extractingPath("$.draft.nodes.tickets_read_1.request.query")
			.isEqualTo(Map.of("state", "open"));
	}

	/// The repair of 150 parts needs more than 1 examination, and a check of a code can wait for a thread.
	@Test
	void uploadChecksEachCodeOnly1TimeWhenMoreThan100PartsNeedAStopScript() {
		LoggedInUser sender = aMember();
		String fields = IntStream.range(0, 150)
			.mapToObj(i -> "\"n" + i + "\": 12345678901234567890123456789012345")
			.collect(Collectors.joining(", ", "{ ", " }"));
		ObjectNode method = OldTemplateFiles.withFields(OldTemplateFiles.method("0", "tickets.read"), fields);
		int checksBefore = SCRIPT_ENGINE.examinedCodes().size();

		MvcTestResult upload = upload(sender, OldTemplateFiles.withSteps(method));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		assertThat(SCRIPT_ENGINE.examinedCodes().size() - checksBefore).as("the checks of the script engine")
			.isEqualTo(150);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("filesAgainstARuleOfAnUpload")
	void uploadNamesThePathInTheConvertedFileAndKeepsNothingWhenItBreaksARuleOfAnUpload(String rule, ObjectNode file,
			String path) {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender, file);

		LoginRequests.assertProblem(upload, HttpStatus.BAD_REQUEST, "invalid-workflow-template");
		List<String> paths = JsonPath.read(LoginRequests.bodyOf(upload), "$.errors[*].path");
		assertThat(paths).as("the paths of the errors").contains(path);
		assertKeeps(0, sender);
	}

	static Stream<Arguments> filesAgainstARuleOfAnUpload() {
		return Stream.of(
				arguments("a name of 101 characters", OldTemplateFiles.correct().put("name", "x".repeat(101)), "/name"),
				arguments("no method", OldTemplateFiles.withSteps(), "/draft/nodes"));
	}

	private void assertKeeps(long templates, LoggedInUser sender) {
		assertThat(WorkflowTemplateRequests.countOf(mongo, sender)).as("the workflow templates of the sender")
			.isEqualTo(templates);
	}

	private static List<Tuple> warningsOf(MvcTestResult template) {
		List<Map<String, Object>> warnings = JsonPath.read(LoginRequests.bodyOf(template), "$.warnings");
		return warnings.stream()
			.map(warning -> tuple(warning.get("alias"), warning.get("path"), warning.get("code")))
			.toList();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private MvcTestResult upload(LoggedInUser sender, ObjectNode file) {
		return WorkflowTemplateRequests.upload(mvc, sender.sessionJwt(), file.toString());
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> nodesOf(Map<String, Object> template) {
		return (Map<String, Object>) ((Map<String, Object>) template.get("draft")).get("nodes");
	}

}
