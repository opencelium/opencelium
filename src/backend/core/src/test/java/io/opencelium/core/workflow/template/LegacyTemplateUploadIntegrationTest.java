package io.opencelium.core.workflow.template;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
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
import io.opencelium.core.testsupport.fake.FakeScriptEngine.Examined;
import io.opencelium.core.testsupport.fixture.OldTemplateFiles;
import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.execution.script.ScriptCheck;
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

	private static final String BODY = "/draft/nodes/objects_make_1/request/body";

	private static volatile ScriptEngine current = SCRIPT_ENGINE;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LegacyTemplateUploadIntegrationTest.class, () -> dataDir);
	}

	@TestBean
	ScriptEngine scriptEngine;

	static ScriptEngine scriptEngine() {
		return (code, inputs, wait) -> current.check(code, inputs, wait);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@AfterEach
	void useTheScriptEngineWithoutWaitsAgain() {
		current = SCRIPT_ENGINE;
	}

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
		assertThat(warningsOf(upload)).as("the warnings of the upload")
			.containsExactly(tuple("script_1", "/draft/nodes/script_1", "stop-script"));
		assertThat(warningsOf(read)).as("the warnings of a read").isEqualTo(warningsOf(upload));
		for (MvcTestResult response : List.of(upload, read, download)) {
			assertThat(response).bodyJson().extractingPath("$.draft.nodes.script_1.code")
				.isEqualTo("// Missing in tickets_read_1: /request/header/Authorization\n"
						+ StopScripts.lastLine("credential"));
		}
	}

	@Test
	void uploadNamesTheNodesAndTheVariablesInTheStopScriptsWhenAConditionAndAPythonScriptHaveNoRule() {
		LoggedInUser sender = aMember();
		String condition = "{%#FFCFB5.(response).body.$.due%} > current_date()";
		ObjectNode file = OldTemplateFiles.withFieldBindings(
				OldTemplateFiles.withSteps(OldTemplateFiles.method("0", "tickets.read").put("color", "#FFCFB5"),
						OldTemplateFiles.withFields(
								OldTemplateFiles.method("1", "objects.make").put("color", "#9EC798"),
								"{ \"title\": \"a\" }"),
						OldTemplateFiles.condition("2", condition)),
				OldTemplateFiles.withLanguage(OldTemplateFiles.fieldBindingFrom(
						List.of("#FFCFB5.(response).body.$.id", "#FFCFB5.(response).body.$.name"), "#9EC798",
						"body.$.title", "RESULT_VAR = VAR_0 + VAR_1"), "python3"));

		MvcTestResult upload = upload(sender, file);

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.keyOf(upload));
		for (MvcTestResult response : List.of(upload, read)) {
			assertThat(response).bodyJson().extractingPath("$.draft.nodes.if_1.condition.$oc_script.code")
				.isEqualTo("// " + condition + "\n// #FFCFB5: tickets_read_1\n" + StopScripts.lastLine("dates"));
			String code = JsonPath.read(LoginRequests.bodyOf(response),
					"$.draft.nodes.objects_make_1.request.body.title.$oc_script.code");
			assertThat(StopScripts.commentOf(code)).containsExactlyInAnyOrder("// RESULT_VAR = VAR_0 + VAR_1",
					"// VAR_0 = #FFCFB5.(response).body.$.id", "// VAR_1 = #FFCFB5.(response).body.$.name",
					"// #FFCFB5: tickets_read_1");
		}
	}

	@Test
	void uploadGivesPartRemovedAfterTheWarningOfATypedCredentialWhenTheQueryHasAPagingValue() {
		LoggedInUser sender = aMember();
		ObjectNode method = OldTemplateFiles.withHeader(OldTemplateFiles.withEndpoint(
				OldTemplateFiles.method("0", "tickets.read"), "{url}/tickets?state=open&offset=@{offset}"),
				"{ \"X-Api-Key\": \"abc\" }");

		MvcTestResult upload = upload(sender, OldTemplateFiles.withSteps(method));

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.keyOf(upload));
		String request = "/draft/nodes/tickets_read_1/request";
		assertThat(warningsOf(upload)).as("the warnings of the upload")
			.containsExactly(tuple("tickets_read_1", request + "/header/X-Api-Key", "possible-credential"),
					tuple("tickets_read_1", request + "/query/offset", "part-removed"));
		assertThat(warningsOf(read)).as("the warnings of a read")
			.containsExactly(tuple("tickets_read_1", request + "/header/X-Api-Key", "possible-credential"));
		assertThat(read).bodyJson().extractingPath("$.draft.nodes.tickets_read_1.request.query")
			.isEqualTo(Map.of("state", "open"));
	}

	@Test
	void uploadGivesCreatedAndTheCauseOfEachOpenPlaceWhenAStepHasAnXmlBodyAndLaterPartsReadItsXmlResponse() {
		LoggedInUser sender = aMember();
		ObjectNode users = OldTemplateFiles.withXmlResponse(
				OldTemplateFiles.withXmlBody(OldTemplateFiles.method("0", "users.read").put("color", "#E6A8D7")));
		ObjectNode objects = OldTemplateFiles.withFields(OldTemplateFiles.method("1", "objects.make"),
				"{ \"title\": \"#E6A8D7.(response).body.$.name\" }");

		MvcTestResult upload = upload(sender,
				OldTemplateFiles.withSteps(users, objects,
						OldTemplateFiles.condition("2", "{%#E6A8D7.(response).body.$.state%} = 'open'"),
						OldTemplateFiles.loopOver("3", "i", "#E6A8D7.(response).body.$.result[]")));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.keyOf(upload));
		for (MvcTestResult response : List.of(upload, read)) {
			List<Map<String, Object>> warnings = JsonPath.read(LoginRequests.bodyOf(response), "$.warnings");
			assertThat(warnings).filteredOn(warning -> "stop-script".equals(warning.get("code")))
				.containsExactlyInAnyOrder(
						StopScripts.warning("users_read_1", "/draft/nodes/users_read_1/request/body", "xml-request"),
						StopScripts.warning("objects_make_1", BODY + "/title", "xml-response"),
						StopScripts.warning("if_1", "/draft/nodes/if_1/condition", "xml-response"),
						StopScripts.warning("loop_1", "/draft/nodes/loop_1/items", "xml-response"));
		}
	}

	/// The open places that have no space at the upload are in each later read.
	@Test
	void uploadGivesThePossibleCredentialsThenTheRemovedPartsAndThenTheOpenPlacesWhenTheyAreMoreThan100Together() {
		LoggedInUser sender = aMember();
		String fields = IntStream.range(0, 40)
			.mapToObj(i -> "\"open_%d\": \"#00AA11.(response).body.$.id\", \"page_%d\": \"@{offset}\", \"token_%d\": \"abc\""
				.formatted(i, i, i))
			.collect(Collectors.joining(", ", "{ ", " }"));

		MvcTestResult upload = upload(sender, OldTemplateFiles
			.withSteps(OldTemplateFiles.withFields(OldTemplateFiles.method("0", "tickets.read"), fields)));

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.keyOf(upload));
		assertThat(codesOf(upload)).as("the codes of the upload").isEqualTo(codes(40, 40, 20));
		assertThat(codesOf(read)).as("the codes of a read").isEqualTo(codes(40, 0, 40));
	}

	/// The repair of 150 parts needs more than 1 examination, and a check of a code can wait for a thread. Each part gets
	/// the same stop script.
	@Test
	void uploadChecksTheCodeOfTheStopScriptsOnly1TimeWhenMoreThan100PartsNeedAStopScript() {
		LoggedInUser sender = aMember();
		String fields = IntStream.range(0, 150)
			.mapToObj(i -> "\"n" + i + "\": 12345678901234567890123456789012345")
			.collect(Collectors.joining(", ", "{ ", " }"));
		ObjectNode method = OldTemplateFiles.withFields(OldTemplateFiles.method("0", "tickets.read"), fields);
		int checksBefore = SCRIPT_ENGINE.examinedCodes().size();

		MvcTestResult upload = upload(sender, OldTemplateFiles.withSteps(method));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		assertThat(SCRIPT_ENGINE.examinedCodes().size() - checksBefore).as("the checks of the script engine")
			.isEqualTo(1);
	}

	@Test
	void uploadGivesAWarningOnlyForTheStopScriptsWhenCoreConvertsOnly1OfTheScriptsOfAFile() {
		LoggedInUser sender = aMember();

		MvcTestResult upload = upload(sender,
				withScripts("RESULT_VAR = VAR_0 + 1;", "RESULT_VAR = ;").put("name", "Scripts"));
		MvcTestResult withAPythonScript = upload(sender, OldTemplateFiles.withFieldBindings(withScripts(),
				OldTemplateFiles.withLanguage(scriptInto("f0", "RESULT_VAR = VAR_0 + 1"), "python3")));

		MvcTestResult read = WorkflowTemplateRequests.read(mvc, sender.sessionJwt(),
				WorkflowTemplateRequests.keyOf(upload));
		WorkflowTemplateRequests.keyOf(withAPythonScript);
		assertThat(warningsOf(upload)).as("the warnings of the upload")
			.containsExactly(tuple("objects_make_1", BODY + "/f1", "stop-script"));
		assertThat(warningsOf(withAPythonScript)).as("the warnings of the upload with a Python script")
			.containsExactly(tuple("objects_make_1", BODY + "/f0", "stop-script"));
		assertThat(warningsOf(read)).as("the warnings of a read").isEqualTo(warningsOf(upload));
		for (MvcTestResult response : List.of(upload, read)) {
			assertThat(response).bodyJson().extractingPath("$.draft.nodes.objects_make_1.request.body.f0")
				.isEqualTo(Map.of("$oc_script",
						Map.of("inputs", Map.of("VAR_0", "{#tickets_read_1.rs.body.$.result[0].id}"), "code",
								"var RESULT_VAR = null;\nRESULT_VAR = VAR_0 + 1;\nreturn RESULT_VAR;")));
		}
	}

	/// The repair of the syntax error needs a second examination, and the upload examines the file again at the end.
	@Test
	void uploadChecksEachDifferentCodeOnly1TimeWhen2CodesAreEqualAndAnotherOneHasASyntaxError() {
		LoggedInUser sender = aMember();
		int checksBefore = SCRIPT_ENGINE.examinedCodes().size();

		MvcTestResult upload = upload(sender,
				withScripts("RESULT_VAR = VAR_0 + 1;", "RESULT_VAR = VAR_0 + 1;", "RESULT_VAR = ;"));

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		List<String> examined = SCRIPT_ENGINE.examinedCodes();
		assertThat(examined.subList(checksBefore, examined.size()))
			.as("the checks of the 2 converted codes and of the stop script")
			.hasSize(3)
			.doesNotHaveDuplicates()
			.contains("var RESULT_VAR = null;\nRESULT_VAR = VAR_0 + 1;\nreturn RESULT_VAR;",
					"var RESULT_VAR = null;\nRESULT_VAR = ;\nreturn RESULT_VAR;");
	}

	/// A name of an input can make the same code incorrect, so the result belongs to the code with its input names.
	@Test
	void uploadChecksTheCodeWithEachListOfInputNamesWhen2EqualCodesHaveDifferentInputs() {
		LoggedInUser sender = aMember();
		ObjectNode file = OldTemplateFiles.withFieldBindings(withScripts("RESULT_VAR = VAR_0 + 1;"),
				OldTemplateFiles.withVariables(scriptInto("f1", "RESULT_VAR = VAR_0 + 1;"), """
						//var VAR_0 = #FFCFB5.(response).body.$.id;
						//var VAR_1 = #FFCFB5.(response).body.$.name;"""));
		int checksBefore = SCRIPT_ENGINE.examined().size();

		MvcTestResult upload = upload(sender, file);

		assertThat(upload).as("the upload").hasStatus(HttpStatus.CREATED);
		List<Examined> examined = SCRIPT_ENGINE.examined();
		String code = "var RESULT_VAR = null;\nRESULT_VAR = VAR_0 + 1;\nreturn RESULT_VAR;";
		assertThat(examined.subList(checksBefore, examined.size())).as("the checks of the script engine")
			.extracting(Examined::code, check -> Set.copyOf(check.inputs()))
			.containsExactlyInAnyOrder(tuple(code, Set.of("VAR_0")), tuple(code, Set.of("VAR_0", "VAR_1")));
	}

	/// The 2 codes wait 4 seconds in the first examination, and the stop script waits 2 seconds in the second one.
	@Test
	void uploadGivesScriptsBusyAndKeepsNothingWhenTheChecksOfAllItsExaminationsWaitLongerThan5SecondsTogether() {
		LoggedInUser sender = aMember();
		FakeScriptEngine waiting = FakeScriptEngine.thatWaitsBeforeEachCheck(Duration.ofSeconds(2));
		current = (code, inputs, wait) -> waiting.check(code, inputs, wait) instanceof ScriptCheck.NoFreeThread noThread
				? noThread : SCRIPT_ENGINE.check(code, inputs, wait);

		MvcTestResult upload = upload(sender, withScripts("RESULT_VAR = VAR_0 + 1;", "RESULT_VAR = ;"));

		LoginRequests.assertProblem(upload, HttpStatus.SERVICE_UNAVAILABLE, "scripts-busy");
		assertKeeps(0, sender);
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

	private static ObjectNode withScripts(String... scripts) {
		ObjectNode file = OldTemplateFiles.withSteps(
				OldTemplateFiles.method("0", "tickets.read").put("color", "#FFCFB5"),
				OldTemplateFiles.withFields(OldTemplateFiles.method("1", "objects.make").put("color", "#9EC798"),
						"{ \"f0\": \"a\", \"f1\": \"b\", \"f2\": \"c\" }"));
		for (int i = 0; i < scripts.length; i++) {
			OldTemplateFiles.withFieldBindings(file, scriptInto("f" + i, scripts[i]));
		}
		return file;
	}

	private static ObjectNode scriptInto(String field, String script) {
		return OldTemplateFiles.fieldBinding("#9EC798", "body.$." + field, script);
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

	private static List<String> codesOf(MvcTestResult template) {
		return JsonPath.read(LoginRequests.bodyOf(template), "$.warnings[*].code");
	}

	private static List<String> codes(int possibleCredentials, int removedParts, int openPlaces) {
		return Stream
			.of(Collections.nCopies(possibleCredentials, "possible-credential"),
					Collections.nCopies(removedParts, "part-removed"), Collections.nCopies(openPlaces, "stop-script"))
			.flatMap(List::stream)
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
