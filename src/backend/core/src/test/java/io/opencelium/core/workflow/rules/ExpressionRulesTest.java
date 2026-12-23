package io.opencelium.core.workflow.rules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the expressions of a workflow. The condition of an IF, the items of a LOOP and the text of each
 * {@code $oc_expr} object in a request are expressions. An expression that does not follow the language gives the error
 * {@code invalid-expression}, and an expression with more than 10,000 characters, or with more than 50 parentheses in
 * each other, gives {@code expression-outside-limits}. The error has the JSON Pointer of the text and the position of
 * the first incorrect character, from 0. For too many characters, the position is 0, and for too many parentheses, it
 * is the index of the 51st one. An expression gives 1 of these errors. No other text of a node is an expression.
 * <p>
 * The error is the same for a new node and for a node without a change. The warnings of a stored workflow name no
 * incorrect expression.
 */
class ExpressionRulesTest {

	/** The text of an expression in a node of {@link #placesOfAnExpression()} that a test replaces. */
	private static final String TEXT = "TEXT";

	/** An expression with only 1 equals sign, at the index 24. */
	private static final String ONE_EQUALS_SIGN = "{#webhook.body.$.limit} = 5";

	private static final String INVALID_EXPRESSION = "invalid-expression";

	private static final String OUTSIDE_LIMITS = "expression-outside-limits";

	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAnExpression")
	void examineGivesInvalidExpressionWithThePositionWhenEachPlaceOfANodeHoldsOneEqualsSign(String path, String alias,
			String node) {
		CheckResult result = WorkflowRules
			.examine(body(WorkflowFixture.withNode(alias, node.replace(TEXT, ONE_EQUALS_SIGN))));

		assertThat(found(result.errors()))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + path, INVALID_EXPRESSION, 24));
	}

	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAnExpression")
	void examineGivesOutsideLimitsAtTheStartWhenEachPlaceOfANodeHoldsMoreThan10000Characters(String path, String alias,
			String node) {
		CheckResult result = WorkflowRules
			.examine(body(WorkflowFixture.withNode(alias, node.replace(TEXT, "'" + "a".repeat(9_999) + "'"))));

		assertThat(found(result.errors()))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + path, OUTSIDE_LIMITS, 0));
	}

	static Stream<Arguments> placesOfAnExpression() {
		String request = "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com/tickets\","
				+ " \"request\": ";
		String expression = "{ \"$oc_expr\": \"TEXT\" }";
		return Stream.of(arguments("/condition", "if_1", "{ \"type\": \"if\", \"condition\": \"TEXT\" }"),
				arguments("/items", "loop_1", "{ \"type\": \"loop\", \"items\": \"TEXT\" }"),
				arguments("/request/path/id/$oc_expr", "request_1",
						request.replace("/tickets", "/tickets/:id") + "{ \"path\": { \"id\": " + expression + " } } }"),
				arguments("/request/query/limit/$oc_expr", "request_1",
						request + "{ \"query\": { \"limit\": " + expression + " } } }"),
				arguments("/request/header/X-Limit/$oc_expr", "request_1",
						request + "{ \"header\": { \"X-Limit\": " + expression + " } } }"),
				arguments("/request/body/$oc_expr", "request_1", request + "{ \"body\": " + expression + " } }"),
				arguments("/request/body/list/1/a~1b/$oc_expr", "request_1",
						request + "{ \"body\": { \"list\": [ 1, { \"a/b\": " + expression + " } ] } } }"),
				arguments("/request/body/limit/$oc_expr", "operation_1",
						"{ \"type\": \"operation\", \"connector\": \"6f1c2a\", \"method\": \"POST\","
								+ " \"url\": \"{url}/tickets\", \"request\": { \"body\": { \"limit\": " + expression
								+ " } } }"));
	}

	/** The last 2 rows have a missing end, so the position is the length of the text. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			!true == false            | 6
			1 == 2 & true             | 7
			'open' == 'new') && true  | 15
			``                        | 0
			{#webhook.body.$.a} &&    | 22
			""")
	void examineGivesThePositionOfTheFirstIncorrectCharacterWhenAConditionDoesNotFollowTheLanguage(String condition,
			int position) {
		assertThat(errorsOf(WorkflowFixture.withNode("if_1", ifWith(condition))))
			.containsExactly(new Found("if_1", "/draft/nodes/if_1/condition", INVALID_EXPRESSION, position));
	}

	@Test
	void examineGivesOutsideLimitsWithThePositionOnlyAtTheConditionWith51ParenthesesWhenAnotherOneHas50() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("(".repeat(50) + "true" + ")".repeat(50)));
		nodes.put("if_2", ifWith("(".repeat(51) + "true" + ")".repeat(51)));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes)))
			.containsExactly(new Found("if_2", "/draft/nodes/if_2/condition", OUTSIDE_LIMITS, 50));
	}

	/** Each other text is a correct expression, or it is no expression and would be an incorrect one. */
	@Test
	void examineGivesOnlyTheErrorOfTheIncorrectExpressionWhenTheOtherTextsAreCorrect() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1",
				ifWith("!({#webhook.body.$.state} in {#webhook.body.$.states}) && {#global.limit} orElse 5 >= -1.5"));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"{#webhook.body.$.tickets[*]}\" }");
		nodes.put("operation_1", """
				{ "type": "operation", "connector": "6f1c2a", "method": "GET", "url": "{url}/tickets",
				  "request": { "query": { "url": { "$oc_expr": "{url} orElse 'https://api.example.com'" } } } }
				""");
		nodes.put("request_1", """
				{ "type": "request", "name": "limit = 5", "method": "POST", "url": "https://api.example.com/a = 5",
				  "request": { "query": { "filter": "limit = 5" }, "header": { "X-Filter": "limit = 5" },
				    "body": { "filter": "limit = 5", "long": "LONG" } } }
				""".replace("LONG", "a".repeat(10_001)));
		nodes.put("if_2", ifWith(ONE_EQUALS_SIGN));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes)))
			.containsExactly(new Found("if_2", "/draft/nodes/if_2/condition", INVALID_EXPRESSION, 24));
	}

	/** The condition has 2 incorrect characters, and the reader stops at the first one. */
	@Test
	void examineGivesOneErrorForEachIncorrectExpressionWhenAWorkflowHasMoreThanOne() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("1 = 2 = 3"));
		nodes.put("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": [ { "$oc_expr": "'open" }, { "$oc_expr": "'open'" }, { "$oc_expr": "1 2" } ] } }
				""");

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("if_1", "/draft/nodes/if_1/condition", INVALID_EXPRESSION, 2),
				new Found("request_1", "/draft/nodes/request_1/request/body/0/$oc_expr", INVALID_EXPRESSION, 5),
				new Found("request_1", "/draft/nodes/request_1/request/body/2/$oc_expr", INVALID_EXPRESSION, 2));
	}

	/** A stored workflow can have an expression that an earlier check accepted. */
	@Test
	void examineGivesTheErrorAndWarningsOfGivesNothingWhenTheNodeOfAStoredWorkflowHasNoChange() {
		ObjectNode workflow = WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": { "$oc_expr": "1 = 2" } } }
				""");
		WorkflowBody stored = body(workflow);

		CheckResult save = WorkflowRules.examine(body(workflow), nodesOf(stored), UnaryOperator.identity());
		CheckResult read = WorkflowRules.warningsOf(stored);

		assertThat(found(save.errors())).as("the errors of the save").containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/$oc_expr", INVALID_EXPRESSION, 2));
		assertThat(save.warnings()).as("the warnings of the save").isEmpty();
		assertThat(read.errors()).as("the errors of the read").isEmpty();
		assertThat(read.warnings()).as("the warnings of the read").isEmpty();
	}

	private static String ifWith(String condition) {
		return "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }";
	}

	private static List<Found> errorsOf(ObjectNode workflow) {
		return found(WorkflowRules.examine(body(workflow)).errors());
	}

	private static WorkflowBody body(ObjectNode workflow) {
		return WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow();
	}

	private static Map<String, ?> nodesOf(WorkflowBody workflow) {
		Map<?, ?> draft = (Map<?, ?>) workflow.fields().get("draft");
		Map<String, Object> nodes = new LinkedHashMap<>();
		((Map<?, ?>) draft.get("nodes")).forEach((alias, node) -> nodes.put((String) alias, node));
		return nodes;
	}

	private static List<Found> found(List<Finding> findings) {
		return findings.stream()
			.map(finding -> new Found(finding.alias(), finding.path(), finding.code().code(), finding.position()))
			.toList();
	}

	/** An error with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code, Integer position) {

	}

}
