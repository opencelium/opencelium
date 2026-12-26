package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.reference.ReferencePath;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rule of a placeholder in an expression: it names a public item of the connector of its node. The first placeholder
 * of an expression that names none gives {@code placeholder-not-usable}, with the JSON Pointer of the text and the index
 * of the opening brace. A condition, the items of a LOOP and a raw request have no connector, so each placeholder in their
 * expressions gives the same error. At a node without a change it is a warning, for each sender, and in a read too.
 * <p>
 * Only a placeholder outside a quoted text counts, and an expression with an error of its own has only that error. A
 * placeholder in another text of a node has no rule. The full {@code path}, {@code query} or {@code header} cannot be an
 * expression, so the rules examine no placeholder there. A node whose connector the sender cannot use has only the
 * finding of the connector.
 * <p>
 * The rules ask for the public items of all connectors together, because the question is a query of the database. The
 * question has the item names in the expressions of the nodes of each connector, and no other name.
 * <p>
 * In the tests, the connector {@value #KEY} has the public items {@code url}, {@code team} and {@code api.version}, and
 * the connector {@value #OTHER_KEY} has the public item {@code host}. Each other name is a protected item, a private item
 * or no item, and the answer to the question shows no difference between them.
 */
class PlaceholderRulesTest {

	private static final String KEY = "6f1c2a";

	private static final String OTHER_KEY = "8b20d4";

	private static final Map<String, Set<String>> PUBLIC_ITEMS = Map.of(KEY, Set.of("url", "team", "api.version"),
			OTHER_KEY, Set.of("host"));

	/** The text of an expression in a node that a test replaces. */
	private static final String TEXT = "TEXT";

	/** The placeholder {@code password} at the index 13 names no public item, and the one before it does. */
	private static final String SECOND_IS_INCORRECT = "{url} orElse {password}";

	private static final String NOT_USABLE = "placeholder-not-usable";

	private static final String CONNECTOR_NOT_USABLE = "connector-not-usable";

	/** The connectors that the sender can use. */
	private Set<String> usableKeys = Set.of(KEY, OTHER_KEY);

	/** The item names by connector key of each question, in the order of the questions. */
	private final List<Map<String, Set<String>>> questions = new ArrayList<>();

	private final UnaryOperator<Set<String>> usableConnectors = keys -> inBoth(keys, usableKeys);

	/** As the connector feature does, the answer leaves out a connector that the sender cannot use. */
	private final UnaryOperator<Map<String, Set<String>>> publicItems = namesByConnector -> {
		questions.add(namesByConnector);
		Map<String, Set<String>> answer = new HashMap<>();
		namesByConnector.forEach((key, names) -> {
			if (usableKeys.contains(key)) {
				answer.put(key, inBoth(names, PUBLIC_ITEMS.get(key)));
			}
		});
		return answer;
	};

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesInARequest")
	void examineNewGivesTheErrorWithThePositionWhenEachPlaceOfAnOperationHoldsAPlaceholderOfNoPublicItem(String path,
			String url, String request) {
		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1",
				node("operation", KEY, "{url}" + url, request.replace(TEXT, SECOND_IS_INCORRECT))));

		assertThat(found(result.errors())).as("the errors")
			.containsExactly(new Found("operation_1", "/draft/nodes/operation_1" + path, NOT_USABLE, 13));
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	/** A raw request has no connector, so also the first placeholder is incorrect. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placesInARequest")
	void examineNewGivesTheErrorAtTheFirstPlaceholderWhenEachPlaceOfARawRequestHoldsOne(String path, String url,
			String request) {
		CheckResult result = examineNew(WorkflowFixture.withNode("request_1",
				node("request", null, "https://api.example.com" + url, request.replace(TEXT, SECOND_IS_INCORRECT))));

		assertThat(found(result.errors())).as("the errors")
			.containsExactly(new Found("request_1", "/draft/nodes/request_1" + path, NOT_USABLE, 0));
	}

	static Stream<Arguments> placesInARequest() {
		String expression = "{ \"$oc_expr\": \"TEXT\" }";
		return Stream.of(
				arguments("/request/path/id/$oc_expr", "/tickets/:id", "{ \"path\": { \"id\": " + expression + " } }"),
				arguments("/request/query/limit/$oc_expr", "/tickets", "{ \"query\": { \"limit\": " + expression + " } }"),
				arguments("/request/header/X-Team/$oc_expr", "/tickets",
						"{ \"header\": { \"X-Team\": " + expression + " } }"),
				arguments("/request/body/$oc_expr", "/tickets", "{ \"body\": " + expression + " }"),
				arguments("/request/body/list/1/a~1b/$oc_expr", "/tickets",
						"{ \"body\": { \"list\": [ 1, { \"a/b\": " + expression + " } ] } }"));
	}

	/** The connector operation of the workflow can use the item, but the IF and the LOOP have no connector. */
	@Test
	void examineNewGivesTheErrorAtTheConditionAndTheItemsWhenThePlaceholderIsPublicInAnotherNode() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("operation_1", operationWith(KEY, "{url}"));
		nodes.put("if_1", ifWith("{url} == 'a'"));
		nodes.put("if_2", ifWith("'a' == {url}"));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"split({url}, ',')\" }");

		CheckResult result = examineNew(WorkflowFixture.withNodes(nodes));

		assertThat(found(result.errors())).containsExactlyInAnyOrder(
				new Found("if_1", "/draft/nodes/if_1/condition", NOT_USABLE, 0),
				new Found("if_2", "/draft/nodes/if_2/condition", NOT_USABLE, 7),
				new Found("loop_1", "/draft/nodes/loop_1/items", NOT_USABLE, 6));
	}

	/**
	 * The smiley of the fourth row is a surrogate pair, 2 characters of a JavaScript text. An item name is case-sensitive. In
	 * the last 2 rows, the quote is a part of a reference and of an item name, so it starts no quoted text.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{password} == {secret}                       | 0
			{url} == {password} && {secret} exists       | 9
			concat({url}, {team}, {password}, {secret})  | 22
			'\uD83D\uDE00' == {password}                 | 8
			'{password}' != {URL}                        | 16
			{#webhook.body.$['a']} == {password}         | 26
			{o'clock} == {password}                      | 0
			""")
	void examineNewGivesOneErrorAtTheFirstIncorrectPlaceholderWhenAnExpressionHasMoreParts(String expression,
			int position) {
		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1", operationWith(KEY, expression)));

		assertThat(found(result.errors())).containsExactly(errorOfTheBody("operation_1", position));
	}

	@Test
	void examineNewGivesAnErrorForEachExpressionWhenMoreThanOneOfANodeHasAnIncorrectPlaceholder() {
		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1", node("operation", KEY, "{url}/tickets", """
				{ "body": [ { "$oc_expr": "{password}" }, { "$oc_expr": "{url}" }, { "$oc_expr": "{team} == {password}" } ] }
				""")));

		assertThat(found(result.errors())).containsExactlyInAnyOrder(
				new Found("operation_1", "/draft/nodes/operation_1/request/body/0/$oc_expr", NOT_USABLE, 0),
				new Found("operation_1", "/draft/nodes/operation_1/request/body/2/$oc_expr", NOT_USABLE, 10));
	}

	/** Each name of {@code operation_1} is public only in the connector of {@code operation_2}, and the opposite. */
	@Test
	void examineNewGivesTheErrorWhenAnItemIsPublicOnlyInTheConnectorOfAnotherNode() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("operation_1", operationWith(KEY, "{url} == {host}"));
		nodes.put("operation_2", operationWith(OTHER_KEY, "{host} == {url}"));

		CheckResult result = examineNew(WorkflowFixture.withNodes(nodes));

		assertThat(found(result.errors())).containsExactlyInAnyOrder(errorOfTheBody("operation_1", 9),
				errorOfTheBody("operation_2", 10));
	}

	/**
	 * The names of the question are those of the expressions, also after the first incorrect one. The URL, the header and
	 * the quoted text hold other names, and the IF has no connector.
	 */
	@Test
	void examineNewAsksOnceForTheNamesInTheExpressionsOfEachConnectorWhenNodesHavePlaceholders() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("operation_1", node("operation", KEY, "{path}/tickets", """
				{ "header": { "X-Team": "{label}" }, "query": { "team": { "$oc_expr": "{team} orElse '{quoted}'" } },
				  "body": { "$oc_expr": "{password} == {url}" } }
				"""));
		nodes.put("operation_2", operationWith(OTHER_KEY, "{host}"));
		nodes.put("operation_3", operationWith(KEY, "{api.version} != {url}"));
		nodes.put("if_1", ifWith("{condition}"));

		CheckResult result = examineNew(WorkflowFixture.withNodes(nodes));

		assertThat(questions).as("the questions")
			.containsExactly(Map.of(KEY, Set.of("team", "password", "url", "api.version"), OTHER_KEY, Set.of("host")));
		assertThat(found(result.errors())).as("the errors")
			.containsExactlyInAnyOrder(errorOfTheBody("operation_1", 0),
					new Found("if_1", "/draft/nodes/if_1/condition", NOT_USABLE, 0));
	}

	/** Each text holds a name that is no public item. The last expression has it in a pattern, which is a quoted text. */
	@Test
	void examineNewAsksNothingAndGivesNoErrorWhenAPlaceholderIsOnlyInAQuotedTextOrInATextThatIsNoExpression() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("operation_1", node("operation", KEY, "{password}/tickets", """
				{ "header": { "Authorization": "{password}", "X-Team": { "$oc_expr": "'{password}' orElse 'none'" } },
				  "body": [ "{password}", { "$oc_expr": "'a' matches 'x{password}'" } ] }
				"""));
		nodes.put("request_1", node("request", null, "https://api.example.com/{password}", """
				{ "header": { "X-Team": "{password}" }, "body": { "$oc_expr": "concat('{password}', '{url}')" } }
				"""));
		nodes.put("if_1", ifWith("{#webhook.body.$.id} == '{password}'"));

		CheckResult result = examineNew(WorkflowFixture.withNodes(nodes));

		assertThat(questions).as("the questions").isEmpty();
		assertThat(found(result.errors())).as("the errors").isEmpty();
	}

	/** Both names give the same response, so it does not show which of them is a public item of the connector. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{url}", "{password}" })
	void examineNewGivesOnlyTheErrorOfTheConnectorWhenTheSenderCannotUseIt(String expression) {
		usableKeys = Set.of(OTHER_KEY);

		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1", operationWith(KEY, expression)));

		assertThat(found(result.errors())).as("the errors")
			.containsExactly(new Found("operation_1", "/draft/nodes/operation_1/connector", CONNECTOR_NOT_USABLE, null));
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	/** Without the field, the node has no connector, so each placeholder in its expressions is incorrect too. */
	@Test
	void examineNewGivesTheErrorOfTheConnectorAndOfThePlaceholderWhenAnOperationHasNoConnectorField() {
		String operation = node("operation", null, "{url}/tickets", "{ \"body\": { \"$oc_expr\": \"{url}\" } }");

		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1", operation));

		assertThat(found(result.errors())).containsExactlyInAnyOrder(
				new Found("operation_1", "/draft/nodes/operation_1/connector", "missing-field", null),
				errorOfTheBody("operation_1", 0));
		assertThat(questions).as("the questions").allMatch(Map::isEmpty);
	}

	/**
	 * A connector key that the database cannot look for has an error of its own. Nobody can use such a connector, so the
	 * node has only that error, and the question of the connector feature must not name the key.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			5             | wrong-type
			null          | wrong-type
			"\\ud800"     | invalid-value
			""")
	void examineNewGivesOnlyTheErrorOfTheConnectorAndNamesNoConnectorInTheQuestionWhenTheConnectorKeyIsUnreadable(
			String connector, String code) {
		String workflow = WorkflowFixture.withNode("operation_1", operationWith(KEY, "{password}"))
			.toString()
			.replace("\"" + KEY + "\"", connector);

		CheckResult result = examineNew(bodyOf(workflow));

		assertThat(found(result.errors()))
			.containsExactly(new Found("operation_1", "/draft/nodes/operation_1/connector", code, null));
		assertThat(questions).as("the questions").allMatch(Map::isEmpty);
	}

	/** The placeholder comes before the error, and it is also incorrect. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{password} = 1                    | invalid-expression  | 11
			lowercase({password})             | expression-function | 0
			{password} matches {password}     | expression-pattern  | 19
			{password} == 1e12345             | expression-outside-limits | 14
			""")
	void examineNewGivesOnlyTheErrorOfTheLanguageWhenAnIncorrectExpressionHasAPlaceholder(String expression,
			String code, int position) {
		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1", operationWith(KEY, expression)));

		assertThat(found(result.errors())).containsExactly(
				new Found("operation_1", "/draft/nodes/operation_1/request/body/$oc_expr", code, position));
	}

	/** Core examines no expression after the one above the limit of all patterns, so the placeholder has no finding. */
	@Test
	void examineNewGivesOnlyOutsideLimitsWhenThePlaceholderIsInAnExpressionAfterTheLimitOfAllPatterns() {
		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1", node("operation", KEY, "{url}/tickets", """
				{ "body": [ { "$oc_expr": "'a' matches '(a{1000}){1000}'" }, { "$oc_expr": "{password}" } ] }
				""")));

		assertThat(found(result.errors())).containsExactly(new Found("operation_1",
				"/draft/nodes/operation_1/request/body/0/$oc_expr", "expression-outside-limits", 12));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "path", "query", "header" })
	void examineNewGivesOnlyExpressionNotPermittedWhenTheExpressionOfAFullPartHasAPlaceholder(String part) {
		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1", node("operation", KEY, "{url}/tickets",
				"{ \"" + part + "\": { \"$oc_expr\": \"{password}\" } }")));

		assertThat(found(result.errors())).containsExactly(new Found("operation_1",
				"/draft/nodes/operation_1/request/" + part, "expression-not-permitted", null));
	}

	/** The value of the placeholder is no clear text, so the header has only the error of the placeholder. */
	@Test
	void examineNewGivesNoClearTextCredentialWhenAnAuthorizationHeaderHasAPlaceholderOfNoPublicItem() {
		CheckResult result = examineNew(WorkflowFixture.withNode("operation_1", node("operation", KEY, "{url}/tickets",
				"{ \"header\": { \"Authorization\": { \"$oc_expr\": \"concat('Bearer ', {password})\" } } }")));

		assertThat(found(result.errors())).containsExactly(new Found("operation_1",
				"/draft/nodes/operation_1/request/header/Authorization/$oc_expr", NOT_USABLE, 18));
	}

	/** The 2 stored nodes of each type are equal. A new name of a node is no change of it. */
	@Test
	void examineGivesAWarningWithThePositionAtANodeWithoutAChangeAndAnErrorAtANewAndAtAChangedNode() {
		String operation = operationWith(KEY, "{team} == {password}");
		String condition = ifWith("1 == {password}");
		ObjectNode stored = WorkflowFixture
			.withNodes(Map.of("same_1", operation, "changed_1", operation, "same_2", condition, "changed_2", condition));
		ObjectNode sent = WorkflowFixture.withNodes(Map.of("same_1", operation, "changed_1",
				operation.replace("POST", "PUT"), "new_1", operation, "same_2", condition, "changed_2",
				condition.replace("1 ==", "12 ==")));
		((ObjectNode) sent.at("/draft/nodes/same_1")).put("name", "Another name");

		CheckResult result = examineChange(sent, stored, true);

		assertThat(found(result.errors())).as("the errors").containsExactlyInAnyOrder(errorOfTheBody("changed_1", 10),
				errorOfTheBody("new_1", 10), new Found("changed_2", "/draft/nodes/changed_2/condition", NOT_USABLE, 6));
		assertThat(warningsWithoutEmptyBlocks(result)).as("the warnings").containsExactlyInAnyOrder(
				errorOfTheBody("same_1", 10), new Found("same_2", "/draft/nodes/same_2/condition", NOT_USABLE, 5));
	}

	/**
	 * For such a sender, the finding of a connector that is not usable is an error at each node. The placeholder gives no
	 * access to a connector, so its finding stays a warning.
	 */
	@Test
	void examineGivesAWarningAtTheNodeWithoutAChangeWhenASenderWhoIsNotTheOwnerChangesAnotherNode() {
		String operation = operationWith(KEY, "{password}");
		ObjectNode stored = WorkflowFixture.withNodes(Map.of("same_1", operation, "changed_1", operation));
		ObjectNode sent = WorkflowFixture
			.withNodes(Map.of("same_1", operation, "changed_1", operationWith(KEY, "{url}")));

		CheckResult result = examineChange(sent, stored, false);

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings").containsExactly(errorOfTheBody("same_1", 0));
	}

	@Test
	void examineGivesOnlyTheWarningOfTheConnectorWhenTheSenderCannotUseTheConnectorOfANodeWithoutAChange() {
		usableKeys = Set.of(OTHER_KEY);
		ObjectNode workflow = WorkflowFixture.withNode("operation_1", operationWith(KEY, "{password}"));

		CheckResult result = examineChange(workflow, workflow, true);

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings")
			.containsExactly(new Found("operation_1", "/draft/nodes/operation_1/connector", CONNECTOR_NOT_USABLE, null));
	}

	/** An item can lose its public access after the save, and the reader can lose the access level on a connector. */
	@Test
	void warningsOfGivesTheWarningOfEachNodeWhenAStoredWorkflowHasPlaceholdersOfNoPublicItem() {
		usableKeys = Set.of(KEY);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("operation_1", operationWith(KEY, "{url} == {password}"));
		nodes.put("operation_2", operationWith(OTHER_KEY, "{password}"));
		nodes.put("operation_3", operationWith(KEY, "{url}"));
		nodes.put("request_1",
				node("request", null, "https://api.example.com", "{ \"body\": { \"$oc_expr\": \"{url}\" } }"));

		CheckResult result = WorkflowRules.warningsOf(bodyOf(WorkflowFixture.withNodes(nodes).toString()),
				usableConnectors, publicItems, GlobalVariableRules::eachUsable);

		assertThat(result.errors()).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings").containsExactlyInAnyOrder(
				errorOfTheBody("operation_1", 9),
				new Found("operation_2", "/draft/nodes/operation_2/connector", CONNECTOR_NOT_USABLE, null),
				errorOfTheBody("request_1", 0));
		assertThat(questions).as("the questions").hasSize(1);
	}

	/**
	 * A result has space for 100 warnings. The node {@code operation_1} alone has 200 incorrect placeholders, and they
	 * must not hide the warning of its global variable or of the connector of another node.
	 */
	@Test
	void examineAndWarningsOfKeepTheWarningOfTheConnectorAndTheVariableWhenMorePlaceholdersThanTheLimitAreIncorrect() {
		usableKeys = Set.of(KEY);
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("operation_1", node("operation", KEY, "{url}/tickets",
				"{ \"header\": { \"X-Team\": \"{#global.team}\" }, \"body\": [] }"));
		nodes.put("operation_2", operationWith(OTHER_KEY, "{host}"));
		ObjectNode workflow = WorkflowFixture.withNodes(nodes);
		ArrayNode list = (ArrayNode) workflow.at("/draft/nodes/operation_1/request/body");
		Collections.nCopies(200, "{password}").forEach(expression -> list.addObject().put("$oc_expr", expression));
		BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> noneUsable = (pathsByName,
				_) -> pathsByName.keySet()
			.stream()
			.collect(Collectors.toMap(Function.identity(), _ -> new VariableFacts(false, false, false, Set.of())));

		CheckResult save = examineChange(workflow, workflow, true, noneUsable);
		CheckResult read = WorkflowRules.warningsOf(bodyOf(workflow.toString()), usableConnectors, publicItems,
				noneUsable);

		assertThat(found(save.errors())).as("the errors of the save").isEmpty();
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		for (CheckResult result : List.of(save, read)) {
			assertThat(found(result.warnings())).as("the warnings of the save, and then of the read").hasSize(100)
				.contains(new Found("operation_2", "/draft/nodes/operation_2/connector", CONNECTOR_NOT_USABLE, null),
						new Found("operation_1", "/draft/nodes/operation_1/request/header/X-Team",
								"global-variable-not-usable", null))
				.filteredOn(warning -> warning.code().equals(NOT_USABLE))
				.hasSize(98);
		}
	}

	/** Examines the workflow of a make, in which each node is new. */
	private CheckResult examineNew(ObjectNode workflow) {
		return examineNew(bodyOf(workflow.toString()));
	}

	private CheckResult examineNew(WorkflowBody workflow) {
		return WorkflowRules.examineNew(workflow, usableConnectors, publicItems, GlobalVariableRules::eachUsable);
	}

	/** Examines the sent workflow as a change of the stored one. */
	private CheckResult examineChange(ObjectNode sent, ObjectNode stored, boolean sentByTheOwner) {
		return examineChange(sent, stored, sentByTheOwner, GlobalVariableRules::eachUsable);
	}

	private CheckResult examineChange(ObjectNode sent, ObjectNode stored, boolean sentByTheOwner,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables) {
		Map<?, ?> draft = (Map<?, ?>) bodyOf(stored.toString()).fields().get("draft");
		Map<String, Object> storedNodes = new HashMap<>();
		((Map<?, ?>) draft.get("nodes")).forEach((alias, node) -> storedNodes.put((String) alias, node));
		return WorkflowRules.examine(bodyOf(sent.toString()), storedNodes, (List<?>) draft.get("order"), sentByTheOwner,
				usableConnectors, publicItems, globalVariables);
	}

	private static Set<String> inBoth(Set<String> texts, Set<String> others) {
		return texts.stream().filter(others::contains).collect(Collectors.toSet());
	}

	/** A connector operation whose full body is the expression. */
	private static String operationWith(String connector, String expression) {
		return node("operation", connector, "{url}/tickets", "{ \"body\": { \"$oc_expr\": \"" + expression + "\" } }");
	}

	private static String ifWith(String condition) {
		return "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }";
	}

	/**
	 * @param connector the connector key; {@code null} for a raw request
	 * @param request   the JSON text of the field {@code request}
	 */
	private static String node(String type, String connector, String url, String request) {
		return "{ \"type\": \"" + type + "\", " + (connector == null ? "" : "\"connector\": \"" + connector + "\", ")
				+ "\"method\": \"POST\", \"url\": \"" + url + "\", \"request\": " + request + " }";
	}

	/** The finding of the placeholder at the index in the expression that is the full body of the request of the node. */
	private static Found errorOfTheBody(String alias, int position) {
		return new Found(alias, "/draft/nodes/" + alias + "/request/body/$oc_expr", NOT_USABLE, position);
	}

	/** An IF of these workflows holds no node, which gives a warning of its own. */
	private static List<Found> warningsWithoutEmptyBlocks(CheckResult result) {
		return found(result.warnings()).stream().filter(warning -> !warning.code().equals("block-empty")).toList();
	}

	private static WorkflowBody bodyOf(String workflow) {
		return WorkflowBody.parse(workflow.getBytes(UTF_8)).orElseThrow();
	}

	private static List<Found> found(List<Finding> findings) {
		return findings.stream()
			.map(finding -> new Found(finding.alias(), finding.path(), finding.code().code(), finding.position()))
			.toList();
	}

	/** An error or a warning with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code, Integer position) {

	}

}
