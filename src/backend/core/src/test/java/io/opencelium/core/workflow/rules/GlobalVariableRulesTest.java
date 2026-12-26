package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.reference.ReferencePath;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the references to global variables, with given facts of each name. An error and a warning have the alias
 * of the node and the JSON Pointer of the text that holds the reference.
 * <ul>
 * <li>{@code global-variable-not-usable}: no global variable has the name, or the OpenCelium user has no
 * {@code execute} on it. This is an error at a new node and at a changed node, and a warning at a node without a
 * change.</li>
 * <li>{@code global-variable-outside-limit}: the workflow limit of the global variable does not have the workflow. This is
 * an error and a warning in the same cases. Only an OpenCelium user with {@code execute} gets it, and it hides none of
 * the next codes.</li>
 * <li>{@code global-variable-path-empty}: a warning for a path that finds nothing in the value. A reference with
 * {@code ?} at its end permits a missing value, so it gets no such warning.</li>
 * <li>{@code secret-not-in-header}: a reference to a secret global variable at a place that is no header of a raw
 * request. This is an error too, and a warning at a node without a change. {@link SecretPlaceRulesTest} has the rules
 * of a secret global variable in a header.</li>
 * </ul>
 * The rules ask for the facts of all names 1 time, because the answer reads the database, and they do not ask for a
 * workflow without a reference to a global variable. They examine the same references as the other rules: no text after
 * a reference with a wrong form, and no text after the limit of the filter conditions. In an expression, only a
 * reference outside a quoted text names a global variable or reads the headers of a request, also when it is between 2
 * quoted texts that look like 1 reference together. An incorrect expression names no global variable. A read of a
 * stored workflow finds the references in the same way.
 */
class GlobalVariableRulesTest {

	private static final String NOT_USABLE = "global-variable-not-usable";

	private static final String OUTSIDE_LIMIT = "global-variable-outside-limit";

	private static final String PATH_EMPTY = "global-variable-path-empty";

	private static final String SECRET_NOT_IN_HEADER = "secret-not-in-header";

	private static final String BLOCK_EMPTY = "block-empty";

	/** A place in an expression between 2 quoted texts that look like 1 reference together, as JSON text. */
	private static final String BETWEEN_QUOTED_TEXTS = "'{#webhook.body.$[\\\"' orElse TEXT orElse '\\\"]}'";

	/** The text in a node of {@link #placesOfAReference()} that a test replaces by a reference. */
	private static final String TEXT = "TEXT";

	private static final VariableFacts UNKNOWN = new VariableFacts(false, false, false, Set.of());

	private static final VariableFacts USABLE = new VariableFacts(true, true, false, Set.of());

	/** The address of the secret, which is the address of a node only in the test of a read of the headers. */
	private static final Set<String> ADDRESSES = Set.of("https://chat.example.com:443");

	private static final VariableFacts SECRET = new VariableFacts(true, true, true, ADDRESSES, Set.of());

	/** A global variable that the OpenCelium user can use, with a workflow limit that does not have the workflow. */
	private static final VariableFacts OUTSIDE = new VariableFacts(true, false, false, Set.of());

	/** The names of each question with their paths, in the order of the questions. */
	private final List<Map<String, Set<ReferencePath>>> questions = new ArrayList<>();

	/** The addresses of each question, in the order of the questions. */
	private final List<Set<String>> addressQuestions = new ArrayList<>();

	/** The facts of each name that a global variable has. */
	private final Map<String, VariableFacts> variables = new HashMap<>();

	/**
	 * Gives the facts of each name of the question, and only paths and addresses of the question, as the global variables
	 * do.
	 */
	private final BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> facts = (pathsByName,
			addresses) -> {
		questions.add(pathsByName);
		addressQuestions.add(addresses);
		return pathsByName.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, asked -> {
			VariableFacts known = variables.getOrDefault(asked.getKey(), UNKNOWN);
			return new VariableFacts(known.usable(), known.insideLimit(), known.secret(),
					known.addresses().stream().filter(addresses::contains).collect(Collectors.toSet()),
					known.pathsWithoutValue().stream().filter(asked.getValue()::contains).collect(Collectors.toSet()));
		}));
	};

	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAReference")
	void examineGivesTheErrorAtTheTextWhenEachPlaceOfANodeNamesAGlobalVariableThatIsNotUsable(String path, String alias,
			String node) {
		CheckResult result = examine(WorkflowFixture.withNode(alias, node.replace(TEXT, "{#global.limit}")));

		assertThat(found(result.errors())).containsExactly(new Found(alias, "/draft/nodes/" + alias + path, NOT_USABLE));
		assertThat(found(result.warnings())).as("the warnings").noneMatch(warning -> !isEmptyBlock(warning));
	}

	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAReference")
	void examineGivesNoErrorAndNoWarningWhenEachPlaceOfANodeNamesAUsableGlobalVariable(String path, String alias,
			String node) {
		variables.put("limit", USABLE);

		CheckResult result = examine(WorkflowFixture.withNode(alias, node.replace(TEXT, "{#global.limit.$.max}")));

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings").noneMatch(warning -> !isEmptyBlock(warning));
	}

	/** An IF and a LOOP of these workflows hold no node, so they also have the warning {@code block-empty}. */
	static Stream<Arguments> placesOfAReference() {
		String url = "{ \"type\": \"request\", \"method\": \"POST\", \"url\": ";
		String request = url + "\"https://api.example.com\", \"request\": ";
		return Stream.of(arguments("/url", "request_1", url + "\"TEXT/tickets\" }"),
				arguments("/url", "request_1", url + "\"https://api.example.com/tickets/TEXT\" }"),
				arguments("/url", "operation_1", "{ \"type\": \"operation\", \"connector\": \"6f1c2a\","
						+ " \"method\": \"GET\", \"url\": \"{url}/objects/TEXT\" }"),
				arguments("/contentType", "request_1",
						url + "\"https://api.example.com\", \"contentType\": \"TEXT\" }"),
				arguments("/contentType", "operation_1", "{ \"type\": \"operation\", \"connector\": \"6f1c2a\","
						+ " \"method\": \"POST\", \"url\": \"{url}/objects\","
						+ " \"contentType\": \"text/plain; charset=TEXT\" }"),
				arguments("/condition", "if_1", "{ \"type\": \"if\", \"condition\": \"TEXT > 5\" }"),
				arguments("/items", "loop_1", "{ \"type\": \"loop\", \"items\": \"TEXT\" }"),
				arguments("/request/path/id", "request_1", url + "\"https://api.example.com/tickets/:id\","
						+ " \"request\": { \"path\": { \"id\": \"TEXT\" } } }"),
				arguments("/request/query/limit", "request_1", request + "{ \"query\": { \"limit\": \"TEXT\" } } }"),
				arguments("/request/header/X-Limit", "operation_1", "{ \"type\": \"operation\","
						+ " \"connector\": \"6f1c2a\", \"method\": \"GET\", \"url\": \"{url}/objects\","
						+ " \"request\": { \"header\": { \"X-Limit\": \"TEXT\" } } }"),
				arguments("/request/body", "request_1", request + "{ \"body\": \"At most TEXT items\" } }"),
				arguments("/request/body/list/1/a~1b", "request_1",
						request + "{ \"body\": { \"list\": [ 1, { \"a/b\": \"TEXT\" } ] } } }"),
				arguments("/request/body/max/$oc_expr", "request_1",
						request + "{ \"body\": { \"max\": { \"$oc_expr\": \"TEXT orElse 2\" } } } }"));
	}

	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAReference")
	void examineGivesAnErrorAtTheTextWhenEachPlaceOfANodeNamesAGlobalVariableWhoseLimitDoesNotHaveTheWorkflow(
			String path, String alias, String node) {
		variables.put("limit", OUTSIDE);

		CheckResult result = examine(WorkflowFixture.withNode(alias, node.replace(TEXT, "{#global.limit}")));

		assertThat(found(result.errors()))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + path, OUTSIDE_LIMIT));
		assertThat(found(result.warnings())).as("the warnings").noneMatch(warning -> !isEmptyBlock(warning));
	}

	/** Each text gives only the codes of its own references, and a text with 2 references outside a limit gives 1 code. */
	@Test
	void examineGivesTheErrorOfTheLimitAndOfTheUnknownNameEachAtItsTextWhenTextsNameBoth() {
		variables.put("limit", OUTSIDE);
		variables.put("other", OUTSIDE);
		variables.put("lead", USABLE);

		CheckResult result = examine(withBody("""
				[ "{#global.limit} to {#global.other}", "{#global.lead}", "{#global.team}",
				  "{#global.limit} of {#global.team}" ]
				"""));

		String body = "/draft/nodes/request_1/request/body/";
		assertThat(found(result.errors())).containsExactlyInAnyOrder(new Found("request_1", body + "0", OUTSIDE_LIMIT),
				new Found("request_1", body + "2", NOT_USABLE), new Found("request_1", body + "3", NOT_USABLE),
				new Found("request_1", body + "3", OUTSIDE_LIMIT));
	}

	/** The body is a wrong place for a secret in each workflow, also in a workflow that the workflow limit has. */
	@Test
	void examineAndWarningsOfGiveTheCodeOfTheLimitAndOfTheSecretWhenABodyNamesASecretWhoseLimitDoesNotHaveTheWorkflow() {
		variables.put("chatToken", new VariableFacts(true, false, true, ADDRESSES, Set.of()));
		ObjectNode workflow = withBody("\"{#global.chatToken}\"");
		String text = "/draft/nodes/request_1/request/body";

		CheckResult make = examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(make.errors())).as("the errors of the make").containsExactlyInAnyOrder(
				new Found("request_1", text, OUTSIDE_LIMIT), new Found("request_1", text, SECRET_NOT_IN_HEADER));
		assertThat(found(make.warnings())).as("the warnings of the make").isEmpty();
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").containsExactlyInAnyOrder(
				new Found("request_1", text, OUTSIDE_LIMIT), new Found("request_1", text, SECRET_NOT_IN_HEADER));
	}

	/** Only the first path finds nothing. The code of the path is a warning also at a new node. */
	@Test
	void examineAndWarningsOfGiveTheCodeOfTheLimitAndOfThePathWhenAPathFindsNothingAndTheLimitDoesNotHaveTheWorkflow() {
		variables.put("limit", new VariableFacts(true, false, false, Set.of(path("$.min"))));
		ObjectNode workflow = withBody("[ \"{#global.limit.$.min}\", \"{#global.limit.$.max}\" ]");
		String texts = "/draft/nodes/request_1/request/body/";

		CheckResult make = examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(make.errors())).as("the errors of the make").containsExactlyInAnyOrder(
				new Found("request_1", texts + "0", OUTSIDE_LIMIT), new Found("request_1", texts + "1", OUTSIDE_LIMIT));
		assertThat(found(make.warnings())).as("the warnings of the make")
			.containsExactly(new Found("request_1", texts + "0", PATH_EMPTY));
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").containsExactlyInAnyOrder(
				new Found("request_1", texts + "0", OUTSIDE_LIMIT), new Found("request_1", texts + "0", PATH_EMPTY),
				new Found("request_1", texts + "1", OUTSIDE_LIMIT));
	}

	/** The workflow limit of a global variable can change after the save of the workflow. */
	@Test
	void examineGivesAWarningOnlyAtTheNodeWithoutAChangeWhenTheLimitDoesNotHaveTheWorkflow() {
		variables.put("limit", OUTSIDE);
		String node = requestWithBody("\"{#global.limit}\"");
		ObjectNode stored = WorkflowFixture.withNodes(Map.of("same_1", node, "changed_1", node));
		ObjectNode sent = WorkflowFixture
			.withNodes(Map.of("same_1", node, "changed_1", node.replace("POST", "PUT"), "new_1", node));

		CheckResult result = WorkflowRules.examine(body(sent), nodesOf(stored), UnaryOperator.identity(), facts);

		assertThat(found(result.errors())).as("the errors").containsExactlyInAnyOrder(
				new Found("changed_1", "/draft/nodes/changed_1/request/body", OUTSIDE_LIMIT),
				new Found("new_1", "/draft/nodes/new_1/request/body", OUTSIDE_LIMIT));
		assertThat(found(result.warnings())).as("the warnings")
			.containsExactly(new Found("same_1", "/draft/nodes/same_1/request/body", OUTSIDE_LIMIT));
	}

	@Test
	void warningsOfGivesAWarningAndNoErrorWhenTheLimitDoesNotHaveTheStoredWorkflow() {
		variables.put("limit", OUTSIDE);

		CheckResult result = WorkflowRules.warningsOf(body(withBody("\"{#global.limit}\"")),
				UnaryOperator.identity(), facts);

		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(found(result.warnings()))
			.containsExactly(new Found("request_1", "/draft/nodes/request_1/request/body", OUTSIDE_LIMIT));
	}

	/** The only header of these places is in a connector operation, and a secret can only be in one of a raw request. */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAReference")
	void examineGivesAnErrorAtTheTextWhenEachPlaceOfANodeNamesASecretGlobalVariable(String path, String alias,
			String node) {
		variables.put("limit", SECRET);

		CheckResult result = examine(WorkflowFixture.withNode(alias, node.replace(TEXT, "{#global.limit}")));

		assertThat(found(result.errors()))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + path, SECRET_NOT_IN_HEADER));
	}

	/** The OpenCelium user must not learn from the error that the name is a secret global variable. */
	@Test
	void examineGivesOnlyTheErrorOfAnUnknownNameWhenASecretGlobalVariableIsNotUsable() {
		variables.put("chatToken", new VariableFacts(false, false, true, Set.of()));

		CheckResult result = examine(withBody("\"{#global.chatToken}\""));

		assertThat(found(result.errors()))
			.containsExactly(new Found("request_1", "/draft/nodes/request_1/request/body", NOT_USABLE));
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	/** The JSON Pointer names the text and not the reference, so a second error of a text would be equal to the first. */
	@Test
	void examineGivesOneErrorForEachTextWhenTextsNameMoreThanOneUnknownGlobalVariable() {
		variables.put("limit", USABLE);

		CheckResult result = examine(withBody("""
				[ "{#global.team} and {#global.lead}", "{#global.limit}", "{#global.limit} of {#global.team}" ]
				"""));

		assertThat(found(result.errors())).containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/0", NOT_USABLE),
				new Found("request_1", "/draft/nodes/request_1/request/body/2", NOT_USABLE));
	}

	@Test
	void examineGivesAWarningAndNoErrorAtTheTextWhenAPathFindsNothing() {
		variables.put("limit", new VariableFacts(true, true, false, Set.of(path("$.min"), path("$.unit.name"))));

		CheckResult result = examine(withBody("""
				[ "{#global.limit}", "{#global.limit.$.max}", "{#global.limit.$.min}",
				  "{#global.limit.$.min} to {#global.limit.$.unit.name}" ]
				"""));

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/2", PATH_EMPTY),
				new Found("request_1", "/draft/nodes/request_1/request/body/3", PATH_EMPTY));
	}

	/** The 2 references have the same path, so the {@code ?} of the reference decides, and not the path. */
	@Test
	void examineGivesAWarningOnlyAtTheTextWithoutAQuestionMarkWhenTheSamePathFindsNothingIn2Texts() {
		variables.put("limit", new VariableFacts(true, true, false, Set.of(path("$.min"))));

		CheckResult result = examine(withBody("[ \"{#global.limit.$.min?}\", \"{#global.limit.$.min}\" ]"));

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings()))
			.containsExactly(new Found("request_1", "/draft/nodes/request_1/request/body/1", PATH_EMPTY));
	}

	/** The {@code ?} permits a missing value, and not a missing global variable. */
	@Test
	void examineGivesTheErrorOfAnUnknownNameWhenTheReferenceEndsWithAQuestionMark() {
		CheckResult result = examine(withBody("[ \"{#global.team?}\", \"{#global.team.$.lead?}\" ]"));

		assertThat(found(result.errors())).containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/0", NOT_USABLE),
				new Found("request_1", "/draft/nodes/request_1/request/body/1", NOT_USABLE));
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	/** Each question reads the database, so 2 nodes with the same name do not ask 2 times. */
	@Test
	void examineAsksOnceForAllNamesWithTheirPathsWhenNodesNameTheSameGlobalVariables() {
		variables.put("limit", USABLE);
		variables.put("team", USABLE);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", requestWithBody("[ \"{#global.limit.$.max}\", \"{#global.team}\" ]"));
		nodes.put("request_2", requestWithBody("[ \"{#global.limit.$.min}\", \"{#global.limit.$.max}\" ]"));

		CheckResult result = examine(WorkflowFixture.withNodes(nodes));

		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(questions).as("the questions").singleElement().satisfies(names -> {
			assertThat(names).containsOnlyKeys("limit", "team");
			assertThat(names.get("limit")).containsExactlyInAnyOrder(path("$.max"), path("$.min"));
		});
	}

	/**
	 * Only the header of a raw request can hold a secret, so the rules need the address of no other node. The 2 last
	 * nodes have no address: a reference is in the host, and the URL is a script.
	 */
	@Test
	void examineAsksOnlyForTheAddressesOfTheRawRequestsWithAGlobalVariableInAHeader() {
		String header = "{ \"header\": { \"X-Team\": \"{#global.team}\" } }";
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("header_1", rawRequest("\"https://chat.example.com/messages\"", header));
		nodes.put("header_2", rawRequest("\"https://chat.example.com:443/users\"", header));
		nodes.put("header_3", rawRequest("\"http://localhost:8080\"", header));
		nodes.put("noReference_1",
				rawRequest("\"https://plain.example.com\"", "{ \"header\": { \"X-Team\": \"a\" } }"));
		nodes.put("body_1", rawRequest("\"https://body.example.com\"", "{ \"body\": \"{#global.team}\" }"));
		nodes.put("host_1", rawRequest("\"https://{#global.team}.example.com\"", header));
		nodes.put("script_1", rawRequest("{ \"$oc_script\": { \"inputs\": {}, \"code\": \"return 5;\" } }", header));

		WorkflowBody workflow = body(WorkflowFixture.withNodes(nodes));
		WorkflowRules.examine(workflow, Map.of(), UnaryOperator.identity(), facts);
		WorkflowRules.warningsOf(workflow, UnaryOperator.identity(), facts);

		assertThat(addressQuestions).as("the addresses in the questions of the save and of the read").hasSize(2)
			.allSatisfy(addresses -> assertThat(addresses).containsExactlyInAnyOrder("https://chat.example.com:443",
					"http://localhost:8080"));
	}

	/** The name of a node has no effect on a run, so a new name is no change of the node. */
	@Test
	void examineGivesAWarningOnlyAtTheNodeWithoutAChangeWhenOtherNodesAreChangedOrNew() {
		String node = requestWithBody("\"{#global.team}\"");
		Map<String, String> stored = new LinkedHashMap<>();
		stored.put("same_1", node);
		stored.put("renamed_1", node);
		stored.put("changed_1", node);
		Map<String, String> sent = new LinkedHashMap<>();
		sent.put("same_1", node);
		sent.put("renamed_1", node.replace("\"type\"", "\"name\": \"Notify\", \"type\""));
		sent.put("changed_1", node.replace("POST", "PUT"));
		sent.put("new_1", node);

		CheckResult result = WorkflowRules.examine(body(WorkflowFixture.withNodes(sent)),
				nodesOf(WorkflowFixture.withNodes(stored)), UnaryOperator.identity(), facts);

		assertThat(found(result.errors())).as("the errors").containsExactlyInAnyOrder(
				new Found("changed_1", "/draft/nodes/changed_1/request/body", NOT_USABLE),
				new Found("new_1", "/draft/nodes/new_1/request/body", NOT_USABLE));
		assertThat(found(result.warnings())).as("the warnings").containsExactlyInAnyOrder(
				new Found("same_1", "/draft/nodes/same_1/request/body", NOT_USABLE),
				new Found("renamed_1", "/draft/nodes/renamed_1/request/body", NOT_USABLE));
	}

	/** A global variable can become secret after the save of the workflow. */
	@Test
	void examineAndWarningsOfGiveAWarningAndNoErrorWhenANodeWithoutAChangeNamesASecretGlobalVariableInItsBody() {
		variables.put("chatToken", SECRET);
		ObjectNode workflow = withBody("\"{#global.chatToken}\"");
		Found warning = new Found("request_1", "/draft/nodes/request_1/request/body", SECRET_NOT_IN_HEADER);

		CheckResult save = WorkflowRules.examine(body(workflow), nodesOf(workflow), UnaryOperator.identity(), facts);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(save.errors())).as("the errors of the save").isEmpty();
		assertThat(found(save.warnings())).as("the warnings of the save").containsExactly(warning);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").containsExactly(warning);
	}

	/** The OpenCelium user must not learn from the warning that the name is a secret global variable. */
	@Test
	void examineAndWarningsOfGiveOnlyTheWarningOfAnUnknownNameWhenANodeWithoutAChangeNamesASecretThatIsNotUsable() {
		variables.put("chatToken", new VariableFacts(false, false, true, Set.of()));
		ObjectNode workflow = withBody("\"{#global.chatToken}\"");
		Found warning = new Found("request_1", "/draft/nodes/request_1/request/body", NOT_USABLE);

		CheckResult save = WorkflowRules.examine(body(workflow), nodesOf(workflow), UnaryOperator.identity(), facts);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(save.errors())).as("the errors of the save").isEmpty();
		assertThat(found(save.warnings())).as("the warnings of the save").containsExactly(warning);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").containsExactly(warning);
	}

	@Test
	void examineGivesTheErrorOfTheConnectorTooWhenANodeNamesAnUnknownGlobalVariable() {
		CheckResult result = WorkflowRules.examine(body(WorkflowFixture.withNode("getTickets_1", """
				{ "type": "operation", "connector": "8b20d4", "method": "GET", "url": "{url}/tickets",
				  "request": { "query": { "team": "{#global.team}" } } }
				""")), Map.of(), _ -> Set.of(), facts);

		assertThat(found(result.errors())).containsExactlyInAnyOrder(
				new Found("getTickets_1", "/draft/nodes/getTickets_1/connector", "connector-not-usable"),
				new Found("getTickets_1", "/draft/nodes/getTickets_1/request/query/team", NOT_USABLE));
	}

	/**
	 * <code>{##</code> gives the text <code>{#</code>, and the name of a node and the description hold no reference. The
	 * last text is a reference, but not to a global variable. The answer changes nothing, so it must cost no query.
	 */
	@Test
	void examineAsksNothingAndGivesNoErrorWhenNoTextIsAReferenceToAGlobalVariable() {
		ObjectNode workflow = WorkflowFixture.withNode("request_1",
				requestWithBody("[ \"{##global.team}\", \"{global.team}\", \"#global.team\","
						+ " \"{#webhook.body.$.team}\" ]"));
		workflow.put("description", "{#global.team}");
		((ObjectNode) workflow.at("/draft/nodes/request_1")).put("name", "{#global.team}");

		CheckResult result = examine(workflow);

		assertThat(questions).as("the questions").isEmpty();
		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	@Test
	void examineGivesOnlyTheErrorOfTheWrongFormWhenTheUnknownNameIsAfterItInTheText() {
		CheckResult result = examine(withBody("\"{#webhook.body.$x} {#global.team}\""));

		assertThat(found(result.errors()))
			.containsExactly(new Found("request_1", "/draft/nodes/request_1/request/body", "invalid-reference"));
	}

	/** The first text has 1,002 conditions, and the examination does not come to the second one. */
	@Test
	void examineGivesOnlyTheErrorOfTheLimitWhenTheUnknownNameIsAfter1000FilterConditions() {
		String overTheLimit = "{#webhook.body.$[?(@.a && @.b)]}".repeat(501);

		CheckResult result = examine(withBody("[ \"" + overTheLimit + "\", \"{#global.team}\" ]"));

		assertThat(found(result.errors()))
			.containsExactly(new Found("request_1", "/draft/nodes/request_1/request/body/0", "outside-limits"));
	}

	@Test
	void examineGives100ErrorsAnd100WarningsWhen101TextsNameAnUnknownNameAnd101PathsFindNothing() {
		variables.put("limit", new VariableFacts(true, true, false, Set.of(path("$.min"))));
		String unknown = "\"{#global.team}\", ".repeat(101);
		String emptyPaths = "\"{#global.limit.$.min}\", ".repeat(101);

		CheckResult result = examine(withBody("[ " + emptyPaths + unknown + "1 ]"));

		assertThat(found(result.errors())).as("the errors").hasSize(100)
			.allMatch(error -> error.code().equals(NOT_USABLE));
		assertThat(found(result.warnings())).as("the warnings").hasSize(100)
			.allMatch(warning -> warning.code().equals(PATH_EMPTY));
	}

	/** A read of a stored workflow has no errors: the save found none, and the access can change after it. */
	@Test
	void warningsOfGivesEachWarningAndNoErrorWhenAStoredWorkflowNamesAGlobalVariableThatIsNotUsable() {
		variables.put("limit", new VariableFacts(true, true, false, Set.of(path("$.min"))));

		CheckResult result = WorkflowRules.warningsOf(
				body(withBody("[ \"{#global.team}\", \"{#global.limit.$.min}\", \"{#global.limit.$.max}\" ]")),
				UnaryOperator.identity(), facts);

		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(found(result.warnings())).containsExactlyInAnyOrder(
				new Found("request_1", "/draft/nodes/request_1/request/body/0", NOT_USABLE),
				new Found("request_1", "/draft/nodes/request_1/request/body/1", PATH_EMPTY));
		assertThat(questions).as("the questions").hasSize(1);
	}

	/** No global variable has the name {@code team}, so a quoted text that counts gives an error and a warning. */
	@Test
	void examineAndWarningsOfAskOnlyForTheNamesOutsideTheQuotedTextsWhenExpressionsHaveBoth() {
		variables.put("limit", USABLE);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": \"{#global.limit.$.max} > '{#global.team}'\" }");
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"['{#global.team}', 'a']\" }");
		nodes.put("request_1", requestWithBody(expression("'{#global.team}' orElse {#global.limit.$.min}")));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);

		CheckResult make = examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(make.errors())).as("the errors of the make").isEmpty();
		assertThat(make.globalVariables()).as("the names of the workflow").containsExactly("limit");
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read")
			.noneMatch(warning -> warning.code().equals(NOT_USABLE));
		assertThat(questions).as("the questions of the make and of the read").hasSize(2).allSatisfy(names -> {
			assertThat(names).containsOnlyKeys("limit");
			assertThat(names.get("limit")).containsExactlyInAnyOrder(path("$.max"), path("$.min"));
		});
	}

	@Test
	void examineAndWarningsOfGiveTheCodeOfAnUnknownNameWhenItsReferenceIsBetween2QuotedTextsThatLookLike1Reference() {
		ObjectNode workflow = withBody(expression(BETWEEN_QUOTED_TEXTS.replace(TEXT, "{#global.team}")));
		Found notUsable = new Found("request_1", "/draft/nodes/request_1/request/body/$oc_expr", NOT_USABLE);

		CheckResult make = examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(make.errors())).as("the errors of the make").containsExactly(notUsable);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").contains(notUsable);
	}

	/** A stored workflow can have an expression that an earlier check accepted. */
	@Test
	void examineAndWarningsOfAskNothingWhenAnIncorrectExpressionNamesAnUnknownGlobalVariable() {
		ObjectNode workflow = withBody(expression("{#global.team} = 5"));

		CheckResult make = examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(make.errors())).as("the errors of the make").containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/$oc_expr", "invalid-expression"));
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").isEmpty();
		assertThat(questions).as("the questions").isEmpty();
	}

	/** Core does not examine an expression at a place that permits none, so the name in it costs no query. */
	@Test
	void examineAndWarningsOfAskNothingWhenTheFullPathQueryAndHeaderAreExpressionsWithAnUnknownGlobalVariable() {
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "path": EXPR, "query": EXPR, "header": EXPR } }
				""".replace("EXPR", expression("{#global.team}")));
		String request = "/draft/nodes/request_1/request/";

		CheckResult make = examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(body(workflow), UnaryOperator.identity(), facts);

		assertThat(found(make.errors())).as("the errors of the make").containsExactlyInAnyOrder(
				new Found("request_1", request + "path", "expression-not-permitted"),
				new Found("request_1", request + "query", "expression-not-permitted"),
				new Found("request_1", request + "header", "expression-not-permitted"));
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").isEmpty();
		assertThat(questions).as("the questions").isEmpty();
	}

	/** The first expression holds only a text, and the second one would copy the secret to another node. */
	@Test
	void examineGivesAnErrorOnlyAtTheReferenceOutsideAQuotedTextWhenExpressionsReadTheHeaderWithASecret() {
		variables.put("chatToken", SECRET);
		String read = "{#sendMessage_1.rq.header.$.Authorization}";
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("sendMessage_1", """
				{ "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
				  "request": { "header": { "Authorization": "Bearer {#global.chatToken}" } } }
				""");
		nodes.put("report_1", requestWithBody("[ " + expression("'" + read + "'") + ", "
				+ expression(BETWEEN_QUOTED_TEXTS.replace(TEXT, read)) + " ]"));

		CheckResult result = examine(WorkflowFixture.withNodes(nodes));

		assertThat(found(result.errors())).containsExactly(new Found("report_1",
				"/draft/nodes/report_1/request/body/1/$oc_expr", "secret-read-by-reference"));
	}

	/**
	 * @param url     the JSON text of the URL
	 * @param request the JSON text of the request
	 */
	private static String rawRequest(String url, String request) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": " + url + ", \"request\": " + request + " }";
	}

	/** Examines the workflow of a make, in which each node is new and each connector is usable. */
	private CheckResult examine(ObjectNode workflow) {
		return WorkflowRules.examine(body(workflow), Map.of(), UnaryOperator.identity(), facts);
	}

	private static boolean isEmptyBlock(Found warning) {
		return warning.code().equals(BLOCK_EMPTY);
	}

	/** A workflow with the raw request {@code request_1}. */
	private static ObjectNode withBody(String body) {
		return WorkflowFixture.withNode("request_1", requestWithBody(body));
	}

	/** @param body the JSON text of the body of the request */
	private static String requestWithBody(String body) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com/tickets\","
				+ " \"request\": { \"body\": " + body + " } }";
	}

	/** The JSON text of an expression in a request. */
	private static String expression(String text) {
		return "{ \"$oc_expr\": \"" + text + "\" }";
	}

	/** A path without an index. */
	private static ReferencePath path(String text) {
		return new ReferencePath(text, List.of());
	}

	private static WorkflowBody body(ObjectNode workflow) {
		return WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow();
	}

	/** The nodes of the workflow by alias, each as the JSON value that a read of the database gives. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> nodesOf(ObjectNode workflow) {
		return (Map<String, Object>) ((Map<String, Object>) body(workflow).fields().get("draft")).get("nodes");
	}

	private static List<Found> found(List<Finding> findings) {
		return findings.stream()
			.map(finding -> new Found(finding.alias(), finding.path(), finding.code().code()))
			.toList();
	}

	/** An error or a warning with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
