package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.bson.Document;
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
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check of the code of a script with the script engine of the application, in the self-host mode.
 * <ul>
 * <li>A make, the 2 changes and the check endpoint give the same error for a syntax error: {@code script-syntax} at the
 * code, with the cause as the message and the number of the line. An error in a regular expression has no field
 * {@code line}. Code that closes its function is such an error too.</li>
 * <li>Code above a limit gives {@code script-outside-limits}. Core keeps nothing for each of these errors.</li>
 * <li>The check runs nothing, so core keeps code without an end.</li>
 * <li>Core does not examine the code of a node without a change, and a read examines no code. The tests write the code
 * that the script engine refuses directly into the stored workflow, as after a new version of the script engine.</li>
 * </ul>
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ScriptCheckIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String THIRD_ETAG = "\"3\"";

	private static final String CODE = "/draft/nodes/script_1/code";

	private static final String INCORRECT_CODE = "const x = 1;\nconst y = ;\nreturn y;";

	/** The JSON Patch that gives the workflow another name. */
	private static final String NEW_NAME = "[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"Count tickets\" } ]";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScriptCheckIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectScripts")
	void checkAndMakeGiveTheErrorAndKeepNothingWhenTheCodeHasASyntaxError(String form, String alias, String node,
			Map<String, Object> error) {
		LoggedInUser owner = aMember();
		String workflow = WorkflowFixture.withNode(alias, node).toString();

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow);

		assertThat(check).as("the check").hasStatusOk();
		assertThat(errorsOf(check)).as("the errors of the check").containsExactly(error);
		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(make)).as("the errors of the make").containsExactly(error);
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isZero();
	}

	/** Each argument: the form, the alias, the node, and each field of the error in the response. */
	static Stream<Arguments> incorrectScripts() {
		return Stream.of(
				arguments("a missing value in line 2", "script_1", script(INCORRECT_CODE),
						error("script_1", CODE, "unexpected token in expression: ';'", 2)),
				arguments("an old form that the strict mode refuses", "script_1", script("with (a) { b; }"),
						error("script_1", CODE, "invalid keyword: with", 1)),
				arguments("an end of the function in line 1", "script_1", script("}\nx();\nfunction b() {"),
						error("script_1", CODE, "Unexpected identifier 'x'", 2)),
				arguments("a second declaration of an input", "script_1",
						"{ \"type\": \"script\", \"inputs\": { \"tickets\": [] }, \"code\": \"const tickets = 5;\" }",
						error("script_1", CODE, "invalid redefinition of parameter name", 1)),
				arguments("a script that gives a value of a body", "request_1", """
						{ "type": "request", "method": "POST", "url": "https://api.example.com/reports", "request": {
						  "body": { "Phone": { "$oc_script": { "code": "const a = 5;\\n\\nreturn a +;" } } } } }
						""", error("request_1", "/draft/nodes/request_1/request/body/Phone/$oc_script/code",
						"unexpected token in expression: ';'", 3)));
	}

	/** The error has no field for the missing line, also not with the value {@code null}. */
	@Test
	void checkAndMakeGiveTheErrorWithoutTheFieldLineWhenARegularExpressionIsIncorrect() {
		LoggedInUser owner = aMember();
		String workflow = WorkflowFixture.withNode("script_1", script("const a = 1;\nreturn /(/.test('a');")).toString();
		Map<String, Object> error = Map.of("alias", "script_1", "path", CODE, "code", "script-syntax", "message",
				"expecting ')'");

		assertThat(errorsOf(WorkflowRequests.check(mvc, owner.sessionJwt(), workflow))).containsExactly(error);
		assertThat(errorsOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow))).containsExactly(error);
	}

	/** The code is a list in 24,000 other lists, which the script engine cannot read. */
	@Test
	void checkAndMakeGiveScriptOutsideLimitsAndKeepNothingWhenTheCodeIsTooDeep() {
		LoggedInUser owner = aMember();
		String workflow = WorkflowFixture
			.withNode("script_1", script("return " + "[".repeat(24_000) + "]".repeat(24_000) + ";"))
			.toString();

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow);

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		for (MvcTestResult response : List.of(check, make)) {
			assertThat(errorsOf(response)).singleElement()
				.satisfies(error -> assertThat(error).containsEntry("alias", "script_1")
					.containsEntry("path", CODE)
					.containsEntry("code", "script-outside-limits")
					.doesNotContainKey("line"));
		}
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isZero();
	}

	@Test
	void changesGiveTheErrorAndKeepNothingWhenTheNewCodeHasASyntaxError() {
		LoggedInUser owner = aMember();
		String key = makeWithScript(owner, "return 5;");
		Document before = StoredWorkflows.workflow(mongo, key);
		Map<String, Object> error = error("script_1", CODE, "unexpected token in expression: ';'", 2);

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				workflowWithScript(INCORRECT_CODE).toString());
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"" + CODE + "\", \"value\": "
						+ JSON.writeValueAsString(INCORRECT_CODE) + " } ]");

		for (MvcTestResult response : List.of(change, patch)) {
			LoginRequests.assertProblem(response, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
			assertThat(errorsOf(response)).containsExactly(error);
		}
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
	}

	/** The first change gives a new name, the second one adds a script, and only the last one changes the stored code. */
	@Test
	void changesAndReadExamineOnlyTheNewAndTheChangedScriptWhenTheScriptEngineRefusesTheStoredCode() {
		LoggedInUser owner = aMember();
		String key = makeWithScript(owner, "return 5;");
		StoredWorkflows.setField(mongo, key, "nodes.script_1.code", INCORRECT_CODE);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("script_1", script(INCORRECT_CODE));
		nodes.put("script_2", script("return 6;"));

		MvcTestResult withANewName = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, NEW_NAME);
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult withANewScript = WorkflowRequests.change(mvc, owner.sessionJwt(), key, SECOND_ETAG,
				WorkflowFixture.withNodes(nodes).toString());
		nodes.put("script_1", script(INCORRECT_CODE + " "));
		MvcTestResult withAChangedCode = WorkflowRequests.change(mvc, owner.sessionJwt(), key, THIRD_ETAG,
				WorkflowFixture.withNodes(nodes).toString());

		for (MvcTestResult response : List.of(withANewName, read, withANewScript)) {
			assertThat(response).hasStatusOk();
			assertThat(WorkflowRequests.fieldsOf(response)).containsEntry("warnings", List.of());
		}
		LoginRequests.assertProblem(withAChangedCode, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(withAChangedCode))
			.containsExactly(error("script_1", CODE, "unexpected token in expression: ';'", 2));
	}

	/** A run of the code would never come to the second line, and the check gives the error of this line. */
	@Test
	void makeKeepsACodeWithoutAnEndAndGivesTheErrorOnlyWhenItHasASyntaxErrorAfterTheLoop() {
		LoggedInUser owner = aMember();
		String withoutAnEnd = "while (true) {}\nreturn 5;";

		MvcTestResult kept = WorkflowRequests.make(mvc, owner.sessionJwt(), workflowWithScript(withoutAnEnd).toString());
		MvcTestResult refused = WorkflowRequests.make(mvc, owner.sessionJwt(),
				workflowWithScript(withoutAnEnd + "}").put("name", "Count tickets").toString());

		WorkflowRequests.keyOf(kept);
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(errorsOf(refused))
			.containsExactly(error("script_1", CODE, "unexpected token in expression: '}'", 2));
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	/** Makes the workflow with only the node {@code script_1}, which core must keep, and gives its key. */
	private String makeWithScript(LoggedInUser owner, String code) {
		return WorkflowRequests
			.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflowWithScript(code).toString()));
	}

	private long workflowsOf(LoggedInUser owner) {
		return mongo.getCollection(StoredWorkflows.COLLECTION).countDocuments(new Document("owner", owner.userId()));
	}

	private static ObjectNode workflowWithScript(String code) {
		return WorkflowFixture.withNode("script_1", script(code));
	}

	/** The JSON text of a script node without an input. */
	private static String script(String code) {
		return "{ \"type\": \"script\", \"code\": " + JSON.writeValueAsString(code) + " }";
	}

	/** Each field of an error of the code {@code script-syntax} in a response. */
	private static Map<String, Object> error(String alias, String path, String message, int line) {
		return Map.of("alias", alias, "path", path, "code", "script-syntax", "message", message, "line", line);
	}

	/** The entries of the field {@code errors} in the response, each with all its fields. */
	private static List<Map<String, Object>> errorsOf(MvcTestResult response) {
		assertThat(WorkflowRequests.fieldsOf(response).get("errors")).as("the field errors").isInstanceOf(List.class);
		return ((List<?>) WorkflowRequests.fieldsOf(response).get("errors")).stream()
			.<Map<String, Object>>map(ScriptCheckIntegrationTest::fieldsOf)
			.toList();
	}

	private static Map<String, Object> fieldsOf(Object entry) {
		Map<String, Object> fields = new LinkedHashMap<>();
		((Map<?, ?>) entry).forEach((name, value) -> fields.put((String) name, value));
		return fields;
	}

}
