package io.opencelium.core.workflow.store;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import io.opencelium.core.testsupport.InvokerRequests;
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
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A workflow with a script node: JavaScript code with a list of its inputs.
 * <ul>
 * <li>Core keeps the script as the owner sent it, and a later node can hold a reference to its result.</li>
 * <li>A make and the check endpoint give the same error for an incorrect script and for an incorrect reference, and core
 * keeps nothing. A secret global variable in an input is such an error.</li>
 * <li>Code with the characters <code>{#</code> gives a warning at the save and at each read.</li>
 * <li>The access level {@code edit} on the workflow is sufficient to add a script, also for an OpenCelium user without a
 * role. A script changes the nodes, so another sender than the owner also needs {@code execute} on each connector.</li>
 * <li>No log line holds a part of a script.</li>
 * </ul>
 * The tests write the owner and the ACL entries of a workflow directly into its document.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class WorkflowScriptIntegrationTest {

	private static final String INVALID_WORKFLOW = "invalid-workflow";

	/** The header {@code ETag} of a new workflow. */
	private static final String FIRST_ETAG = "\"1\"";

	private static final String SECOND_ETAG = "\"2\"";

	private static final String CODE = "/draft/nodes/script_1/code";

	/** A raw request with only its necessary fields. */
	private static final String REQUEST = """
			{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
			""";

	/** The script of the node {@code script_1}, which reads the node {@code getTickets_1}. */
	private static final String SCRIPT = """
			{ "type": "script", "name": "Count the open tickets",
			  "inputs": { "tickets": "{#getTickets_1.rs.body.$.result}" },
			  "code": "const open = tickets.filter(t => t.state === 'open');\\nreturn { open: open.length };" }
			""";

	/** A script without an input. */
	private static final String SMALL_SCRIPT = "{ \"type\": \"script\", \"code\": \"return 5;\" }";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkflowScriptIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	/** The inputs have a value of each JSON type. The patch removes them, because a script does not need an input. */
	@Test
	void makeAndPatchKeepTheScriptAsSentWhenALaterNodeReadsItsResult() {
		LoggedInUser owner = aMember();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("getTickets_1", operation(connector, "GET", "\"query\": { \"state\": \"new\" }"));
		nodes.put("script_1", """
				{ "type": "script", "name": "Count the open tickets",
				  "inputs": { "tickets": "{#getTickets_1.rs.body.$.result}", "limit": 1.50, "all": true, "none": null,
				    "states": [ "open", { "$oc_expr": "{#webhook.body.$.state?} orElse 'new'" } ] },
				  "code": "\\n\\tconst open = tickets.filter(t => t.state === 'open' || t.size > \\"ä\\");\\n\\nreturn { open };  " }
				""");
		nodes.put("createReport_1", operation(connector, "POST",
				"\"body\": { \"Open\": \"{#script_1.result.$.open}\", \"All\": \"{#script_1.result}\" }"));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		((ObjectNode) workflow.get("draft")).putObject("layout").putObject("script_1").put("x", 80).put("y", 120);

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString());

		String key = WorkflowRequests.keyOf(make);
		assertKept(make, workflow);
		assertKept(WorkflowRequests.read(mvc, owner.sessionJwt(), key), workflow);
		ObjectNode changed = workflow.deepCopy();
		ObjectNode script = (ObjectNode) changed.at("/draft/nodes/script_1");
		script.remove("inputs");
		script.put("code", "return { open: 5 };");
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG, """
				[ { "op": "remove", "path": "/draft/nodes/script_1/inputs" },
				  { "op": "replace", "path": "/draft/nodes/script_1/code", "value": "return { open: 5 };" } ]
				""");
		assertThat(patch).as("the patch").hasStatusOk();
		assertKept(patch, changed);
		assertKept(WorkflowRequests.read(mvc, owner.sessionJwt(), key), changed);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectWorkflows")
	void checkAndMakeGiveTheErrorAndKeepNothingWhenAScriptOrAReferenceIsIncorrect(String form, Tuple error,
			ObjectNode workflow) {
		LoggedInUser owner = aMember();

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow.toString());
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString());

		assertThat(check).as("the check").hasStatusOk();
		assertThat(findings(check, "errors")).as("the errors of the check").containsExactly(error);
		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(make, "errors")).as("the errors of the make").containsExactly(error);
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isZero();
	}

	/** Each argument: the form, the alias with the JSON Pointer and the code of the error, and the workflow. */
	static Stream<Arguments> incorrectWorkflows() {
		String reader = requestWithBody("{#script_1.result.$.open}");
		return Stream.of(
				arguments("an unknown field", error("script_1", "/colour", "unknown-field"),
						nodes("script_1", SMALL_SCRIPT.replace("\"code\"", "\"colour\": \"red\", \"code\""))),
				arguments("a reserved word as an input", error("script_1", "/inputs/class", "invalid-input-name"),
						nodes("script_1", withInput("class", "5"))),
				arguments("an incorrect expression in an input",
						error("script_1", "/inputs/limit/$oc_expr", "invalid-expression"),
						nodes("script_1", withInput("limit", "{ \"$oc_expr\": \"1 = 5\" }"))),
				arguments("an input that reads a later node",
						error("script_1", "/inputs/tickets", "reference-not-before"),
						nodes("script_1", SCRIPT, "getTickets_1", REQUEST)),
				arguments("a script after its reader",
						error("createReport_1", "/request/body/Open", "reference-not-before"),
						nodes("createReport_1", reader, "script_1", SMALL_SCRIPT)),
				arguments("the response of a script",
						error("createReport_1", "/request/body/Open", "invalid-reference"),
						nodes("script_1", SMALL_SCRIPT, "createReport_1", requestWithBody("{#script_1.rs.body}"))),
				arguments("the result of a node that is no script",
						error("createReport_1", "/request/body/Open", "invalid-reference"),
						nodes("getTickets_1", REQUEST, "script_1", SCRIPT, "createReport_1",
								requestWithBody("{#getTickets_1.result.$.open}"))));
	}

	/** The owner can use the global variable, so only the place of the secret is incorrect. */
	@Test
	void makeGivesTheErrorOfThePlaceAndKeepsNothingWhenAnInputNamesASecretGlobalVariable() {
		LoggedInUser owner = aMember();
		String name = GlobalVariableRequests.aName();
		String secret = "Secret" + UUID.randomUUID();
		GlobalVariableRequests.keyOf(GlobalVariableRequests.make(mvc, owner.sessionJwt(),
				GlobalVariableRequests.secretBody(name, secret, "https://chat.example.com").toString()));

		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(),
				nodes("script_1", withInput("token", "\"Bearer {#global." + name + "}\"")).toString());

		LoginRequests.assertProblem(make, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(make, "errors")).containsExactly(error("script_1", "/inputs/token", "secret-not-in-header"));
		assertThat(make).bodyText().doesNotContain(secret);
		assertThat(workflowsOf(owner)).as("the workflows of the owner").isZero();
	}

	/** The change of the workflow name does not change the node, and the warning stays. */
	@Test
	void eachResponseGivesTheWarningWhenTheCodeHoldsTheStartOfAReference() {
		LoggedInUser owner = aMember();
		String workflow = nodes("script_1", SMALL_SCRIPT.replace("return 5;", "return '{#x}';")).toString();

		MvcTestResult check = WorkflowRequests.check(mvc, owner.sessionJwt(), workflow);
		MvcTestResult make = WorkflowRequests.make(mvc, owner.sessionJwt(), workflow);

		String key = WorkflowRequests.keyOf(make);
		MvcTestResult read = WorkflowRequests.read(mvc, owner.sessionJwt(), key);
		MvcTestResult patch = WorkflowRequests.patch(mvc, owner.sessionJwt(), key, FIRST_ETAG,
				"[ { \"op\": \"replace\", \"path\": \"/name\", \"value\": \"Count tickets\" } ]");
		assertThat(findings(check, "errors")).as("the errors of the check").isEmpty();
		for (MvcTestResult response : List.of(check, make, read, patch)) {
			assertThat(response).hasStatus2xxSuccessful();
			assertThat(findings(response, "warnings")).as("the warnings")
				.containsExactly(tuple("script_1", CODE, "reference-in-code"));
		}
		assertThat(WorkflowRequests.fieldsOf(read).get("warnings")).as("the warnings of the read")
			.isEqualTo(WorkflowRequests.fieldsOf(make).get("warnings"));
	}

	/** Core keeps the first workflow and refuses the second one. The marker is in the code, in a text and in a key. */
	@Test
	void makeShowsNoPartOfAScriptInTheLogAndInARefusalWhenAWorkflowHasAScript(CapturedOutput output) {
		LoggedInUser owner = aMember();
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		String script = """
				{ "type": "script", "code": "return 'MARKER {#';", "inputs": { "data": { "MARKER": "MARKER" } } }
				""".replace("MARKER", marker);

		MvcTestResult kept = WorkflowRequests.make(mvc, owner.sessionJwt(), nodes("script_1", script).toString());
		MvcTestResult refused = WorkflowRequests.make(mvc, owner.sessionJwt(),
				nodes("script_1", script.replace("\"data\"", "\"let\"")).put("name", "Count tickets").toString());

		WorkflowRequests.keyOf(kept);
		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(refused, "errors")).containsExactly(error("script_1", "/inputs/let", "invalid-input-name"));
		assertThat(refused).bodyText().doesNotContain(marker);
		assertThat(output.getAll()).as("the log").doesNotContain(marker);
	}

	/** Each access level from {@code edit} on contains {@code edit}. The sender uses the 2 endpoints of a change. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "edit", "delete", "admin" })
	void changeKeepsTheScriptsWhenASenderWithoutARoleHasEditOnTheWorkflow(String level) {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aUserWithoutARole();
		String key = make(owner, nodes("getTickets_1", REQUEST));
		setEntry(key, editor, level);
		ObjectNode with1Script = nodes("getTickets_1", REQUEST, "script_1", SCRIPT);

		MvcTestResult change = WorkflowRequests.change(mvc, editor.sessionJwt(), key, FIRST_ETAG, with1Script.toString());
		MvcTestResult patch = WorkflowRequests.patch(mvc, editor.sessionJwt(), key, SECOND_ETAG, addScript("script_2"));

		assertThat(change).as("the change of the full workflow").hasStatusOk();
		assertKept(change, with1Script);
		assertThat(patch).as("the change of some parts").hasStatusOk();
		assertKept(WorkflowRequests.read(mvc, owner.sessionJwt(), key),
				nodes("getTickets_1", REQUEST, "script_1", SCRIPT, "script_2", SMALL_SCRIPT));
	}

	/** An owner can lose the role after the make, and the access level of an owner comes from no role. */
	@Test
	void changeKeepsTheScriptWhenTheOwnerHasNoRole() {
		LoggedInUser owner = aUserWithoutARole();
		String key = make(aMember(), nodes("getTickets_1", REQUEST));
		StoredWorkflows.setField(mongo, key, "owner", owner.userId());
		ObjectNode withAScript = nodes("getTickets_1", REQUEST, "script_1", SCRIPT);

		MvcTestResult change = WorkflowRequests.change(mvc, owner.sessionJwt(), key, FIRST_ETAG, withAScript.toString());

		assertThat(change).as("the change").hasStatusOk();
		assertKept(WorkflowRequests.read(mvc, owner.sessionJwt(), key), withAScript);
	}

	/** With {@code edit}, core keeps the same change, so only the access level refuses it before. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "view", "execute" })
	void changeGivesStatus403AndKeepsNothingUntilTheLevelIsEditWhenASenderAddsAScript(String level) {
		LoggedInUser sender = aUserWithoutARole();
		String key = make(aMember(), nodes("getTickets_1", REQUEST));
		setEntry(key, sender, level);
		Document before = StoredWorkflows.workflow(mongo, key);
		String withAScript = nodes("getTickets_1", REQUEST, "script_1", SMALL_SCRIPT).toString();

		MvcTestResult change = WorkflowRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, withAScript);
		MvcTestResult patch = WorkflowRequests.patch(mvc, sender.sessionJwt(), key, FIRST_ETAG, addScript("script_1"));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(patch, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
		setEntry(key, sender, "edit");
		assertThat(WorkflowRequests.change(mvc, sender.sessionJwt(), key, FIRST_ETAG, withAScript))
			.as("the change with edit")
			.hasStatusOk();
	}

	/** The new script reads the node with the connector of the owner, which stays as it is. */
	@Test
	void changeGivesOnlyTheErrorOfTheConnectorUntilTheSenderHasExecuteWhenTheSenderAddsAScript() {
		LoggedInUser owner = aMember();
		LoggedInUser editor = aUserWithoutARole();
		String connector = ConnectorRequests.makeWithANewInvoker(mvc, owner);
		String operation = operation(connector, "GET", "\"query\": { \"state\": \"new\" }");
		String key = make(owner, nodes("getTickets_1", operation));
		setEntry(key, editor, "edit");
		Document before = StoredWorkflows.workflow(mongo, key);
		ObjectNode withAScript = nodes("getTickets_1", operation, "script_1", SCRIPT);

		MvcTestResult refused = WorkflowRequests.change(mvc, editor.sessionJwt(), key, FIRST_ETAG,
				withAScript.toString());

		LoginRequests.assertProblem(refused, HttpStatus.BAD_REQUEST, INVALID_WORKFLOW);
		assertThat(findings(refused, "errors"))
			.containsExactly(error("getTickets_1", "/connector", "connector-not-usable"));
		assertThat(StoredWorkflows.workflow(mongo, key)).as("the stored workflow").isEqualTo(before);
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), connector,
				InvokerRequests.shareBody(LoginRequests.usernameOf(mongo, editor), "execute")))
			.as("the share of the connector")
			.hasStatusOk();
		MvcTestResult change = WorkflowRequests.change(mvc, editor.sessionJwt(), key, FIRST_ETAG, withAScript.toString());
		assertThat(change).as("the change with execute on the connector").hasStatusOk();
		assertKept(WorkflowRequests.read(mvc, owner.sessionJwt(), key), withAScript);
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private LoggedInUser aUserWithoutARole() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents);
	}

	/** Makes the workflow of the owner, which core must keep, and gives its key. */
	private String make(LoggedInUser owner, ObjectNode workflow) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	/** Gives the workflow 1 ACL entry, in place of the entries that it has. */
	private void setEntry(String key, LoggedInUser user, String level) {
		StoredWorkflows.setField(mongo, key, "acl", List.of(userEntry(user, level)));
	}

	private long workflowsOf(LoggedInUser owner) {
		return mongo.getCollection(StoredWorkflows.COLLECTION).countDocuments(new Document("owner", owner.userId()));
	}

	/** Asserts that the read form in the response has the draft of the workflow and no warning. */
	private static void assertKept(MvcTestResult response, ObjectNode workflow) {
		assertThat(WorkflowRequests.fieldsOf(response)).as("the read form")
			.containsEntry("draft", WorkflowRequests.fieldsOf(workflow.toString()).get("draft"))
			.containsEntry("warnings", List.of());
	}

	/** Each entry of the field {@code errors} or {@code warnings}, which has a message: alias, JSON Pointer and code. */
	private static List<Tuple> findings(MvcTestResult response, String field) {
		assertThat(WorkflowRequests.fieldsOf(response).get(field)).as("the field %s", field).isInstanceOf(List.class);
		List<Map<?, ?>> entries = ((List<?>) WorkflowRequests.fieldsOf(response).get(field)).stream()
			.<Map<?, ?>>map(entry -> (Map<?, ?>) entry)
			.toList();
		assertThat(entries).allSatisfy(entry -> assertThat((String) entry.get("message")).as("the message").isNotBlank());
		return entries.stream().map(entry -> tuple(entry.get("alias"), entry.get("path"), entry.get("code"))).toList();
	}

	/** @param path the JSON Pointer of the incorrect part from its node on */
	private static Tuple error(String alias, String path, String code) {
		return tuple(alias, "/draft/nodes/" + alias + path, code);
	}

	/** @param aliasesAndNodes each alias with the JSON text of its node after it, in the order of the workflow */
	private static ObjectNode nodes(String... aliasesAndNodes) {
		Map<String, String> nodes = new LinkedHashMap<>();
		for (int i = 0; i < aliasesAndNodes.length; i += 2) {
			nodes.put(aliasesAndNodes[i], aliasesAndNodes[i + 1]);
		}
		return WorkflowFixture.withNodes(nodes);
	}

	/** The JSON Patch that adds the script without an input at the end of the order. */
	private static String addScript(String alias) {
		return """
				[ { "op": "add", "path": "/draft/nodes/ALIAS", "value": SCRIPT },
				  { "op": "add", "path": "/draft/order/-", "value": { "alias": "ALIAS" } } ]
				""".replace("ALIAS", alias).replace("SCRIPT", SMALL_SCRIPT);
	}

	/** @param request the JSON text of the fields of the request */
	private static String operation(String connector, String method, String request) {
		return "{ \"type\": \"operation\", \"connector\": \"" + connector + "\", \"method\": \"" + method
				+ "\", \"url\": \"{url}/tickets\", \"request\": { " + request + " } }";
	}

	private static String requestWithBody(String text) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com/reports\","
				+ " \"request\": { \"body\": { \"Open\": \"" + text + "\" } } }";
	}

	/** @param value the JSON text of the value of the input */
	private static String withInput(String name, String value) {
		return "{ \"type\": \"script\", \"inputs\": { \"" + name + "\": " + value + " }, \"code\": \"return 5;\" }";
	}

}
