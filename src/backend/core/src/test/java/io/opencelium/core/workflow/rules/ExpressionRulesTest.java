package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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
 * The rules of the expressions of a workflow. The condition of an IF, the items of a LOOP and the text of each
 * {@code $oc_expr} object in a request and in an input of a script are expressions. A script can be the condition or the
 * items, and then only such an object in it is an expression. An expression that does not follow the language gives the
 * error {@code invalid-expression}. An unknown function and a wrong number of arguments give {@code expression-function}, and
 * a value after {@code matches} that is not a correct pattern gives {@code expression-pattern}. An expression with more
 * than 10,000 characters, or with more than 50 parentheses, lists and functions in each other, gives
 * {@code expression-outside-limits}, and also an expression with a pattern above a limit. The error has the JSON Pointer
 * of the text and the position of the first incorrect character, from 0. For too many characters, the position is 0, and
 * for each other limit, it is the start of the part above it. An expression gives 1 of these errors. No other text of a
 * node is an expression.
 * <p>
 * The patterns of a workflow have 10,000 characters or less and a size of 50,000 or less together, also those of an
 * incorrect expression. The size counts the parts after each repetition is written out. Above one of these limits, the
 * rules examine no more expressions.
 * <p>
 * The error is the same for a new node and for a node without a change. The warnings of a stored workflow name no
 * incorrect expression.
 * <p>
 * A quoted text of an expression that holds <code>{#</code> is a text and no reference, so a correct expression with it
 * gets the warning {@code reference-in-quoted-text}, at a save and at a read of the stored workflow. The warning has no
 * position, and an expression has it 1 time.
 */
class ExpressionRulesTest {

	/** The text of an expression in a node of {@link #placesOfAnExpression()} that a test replaces. */
	private static final String TEXT = "TEXT";

	/** An expression with only 1 equals sign, at the index 24. */
	private static final String ONE_EQUALS_SIGN = "{#webhook.body.$.limit} = 5";

	private static final String INVALID_EXPRESSION = "invalid-expression";

	private static final String OUTSIDE_LIMITS = "expression-outside-limits";

	private static final String REFERENCE_IN_QUOTED_TEXT = "reference-in-quoted-text";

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
								+ " } } }"),
				arguments("/url/$oc_script/inputs/limit/$oc_expr", "request_1",
						"{ \"type\": \"request\", \"method\": \"GET\", \"url\": " + scriptWith(expression) + " }"),
				arguments("/condition/$oc_script/inputs/limit/$oc_expr", "if_1",
						"{ \"type\": \"if\", \"condition\": " + scriptWith(expression) + " }"),
				arguments("/items/$oc_script/inputs/limit/1/a~1b/$oc_expr", "loop_1",
						"{ \"type\": \"loop\", \"items\": " + scriptWith("[ 1, { \"a/b\": " + expression + " } ]") + " }"),
				arguments("/request/header/X-Limit/$oc_script/inputs/limit/$oc_expr", "request_1",
						request + "{ \"header\": { \"X-Limit\": " + scriptWith(expression) + " } } }"),
				arguments("/request/body/limit/$oc_script/inputs/limit/$oc_expr", "request_1",
						request + "{ \"body\": { \"limit\": " + scriptWith(expression) + " } } }"));
	}

	/** The JSON text of a script in a field, with the JSON text of the value of its input {@code limit}. */
	private static String scriptWith(String input) {
		return "{ \"$oc_script\": { \"inputs\": { \"limit\": " + input + " }, \"code\": \"return limit;\" } }";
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

	/** A text in place of the script would be an expression. The input and the code would each be an incorrect one. */
	@Test
	void examineAndWarningsOfGiveNothingWhenAScriptAsAConditionAndAsItemsHoldsTextsThatLookLikeExpressions() {
		String script = "{ \"$oc_script\": { \"inputs\": { \"limit\": \"a = 5\", \"list\": [ \"'{#global.a}' = 'open\" ] },"
				+ " \"code\": \"const a = 5;\" } }";
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", "{ \"type\": \"if\", \"condition\": " + script + " }");
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": " + script + " }");
		WorkflowBody workflow = body(WorkflowFixture.withNodes(nodes));

		assertThat(warningsOfTheSaveAndTheRead(workflow)).isEmpty();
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

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			lowercase('A') == 'a'                        | expression-function       | 0
			{#webhook.body.$.state} == Lower('A')        | expression-function       | 27
			{#webhook.body.$.state} == lower()           | expression-function       | 27
			replace('a', 'b') == 'a'                     | expression-function       | 0
			'srv-1' matches 'srv-[0-9'                   | expression-pattern        | 16
			'srv-1' !matches '(?!a)'                     | expression-pattern        | 17
			'srv-1' matches {#webhook.body.$.pattern}    | expression-pattern        | 16
			'srv-1' matches '(a{1000}){1000}'            | expression-outside-limits | 16
			['a', 'b'                                    | invalid-expression        | 9
			""")
	void examineGivesTheCodeAndTheStartOfThePartWhenAFunctionOrAPatternOfAConditionIsIncorrect(String condition,
			String code, int position) {
		assertThat(errorsOf(WorkflowFixture.withNode("if_1", ifWith(condition))))
			.containsExactly(new Found("if_1", "/draft/nodes/if_1/condition", code, position));
	}

	@Test
	void examineGivesOutsideLimitsAtTheStartOfThePatternWhenItIsTooLongAndExaminesTheNextExpression() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("'a' matches '" + "a".repeat(1_001) + "'"));
		nodes.put("if_2", ifWith("1 = 2"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("if_1", "/draft/nodes/if_1/condition", OUTSIDE_LIMITS, 12),
				new Found("if_2", "/draft/nodes/if_2/condition", INVALID_EXPRESSION, 2));
	}

	@Test
	void examineGivesNoErrorWhenTheListsTheFunctionsAndThePatternsAreCorrect() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("lower('A') in ['a', 'b'] && 'srv-1' matches 'srv-[0-9]+'"));
		nodes.put("loop_1", "{ \"type\": \"loop\", \"items\": \"split({#webhook.body.$.tags}, ',')\" }");
		nodes.put("request_1", requestWithBody("{ \"tags\": { \"$oc_expr\": \"[{#webhook.body.$.tag}, 'new', []]\" } }"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).isEmpty();
	}

	/** The limit is for 1 workflow, so an examination before does not count. */
	@Test
	void examineGivesNoErrorWhenThePatternsOf2ExpressionsHaveASizeOf50000Together() {
		ObjectNode workflow = WorkflowFixture.withNodes(nodesWithPatterns("(a{48}){999}", "b{50}"));

		assertThat(errorsOf(workflow)).as("the errors of the first examination").isEmpty();
		assertThat(errorsOf(workflow)).as("the errors of the second examination").isEmpty();
	}

	/** The last condition is incorrect, and the examination does not come to it. */
	@Test
	void examineGivesOutsideLimitsOnlyAtTheExpressionAboveTheLimitWhenThePatternsHaveASizeAbove50000() {
		Map<String, String> nodes = nodesWithPatterns("(a{48}){999}", "b{51}");
		nodes.put("if_2", ifWith("1 = 2"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/$oc_expr", OUTSIDE_LIMITS, 12));
	}

	/** The last pattern repeats its character 2 to the power of 64 times, which is 0 in a {@code long}. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("patternsWithASizeAbove50000")
	void examineExaminesNoMoreExpressionsWhen1PatternHasASizeAbove50000(String form, String pattern) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("'a' matches '" + pattern + "'"));
		nodes.put("if_2", ifWith("1 = 2"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes)))
			.containsExactly(new Found("if_1", "/draft/nodes/if_1/condition", OUTSIDE_LIMITS, 12));
	}

	static Stream<Arguments> patternsWithASizeAbove50000() {
		return Stream.of(arguments("1,000,000 repetitions", "(a{1000}){1000}"),
				arguments("2 to the power of 64 repetitions", "(".repeat(64) + "a" + "){2}".repeat(64)));
	}

	/** The usual form of an email address, with the largest lengths of its parts. */
	@Test
	void examineGivesNoErrorWhen70ExpressionsHaveAPatternForAnEmailAddress() {
		List<String> expressions = Collections.nCopies(70,
				"'a' matches '[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,255}\\\\.[A-Za-z]{2,24}'");

		assertThat(errorsOf(withExpressions(expressions))).isEmpty();
	}

	@Test
	void examineGivesNoErrorWhenThePatternsOf10ExpressionsHave10000CharactersTogether() {
		List<String> expressions = Collections.nCopies(10, "'a' matches '" + "a".repeat(1_000) + "'");

		assertThat(errorsOf(withExpressions(expressions))).isEmpty();
	}

	/** The last expression is incorrect, and the examination does not come to it. */
	@Test
	void examineGivesOutsideLimitsOnlyAtTheExpressionAboveTheLimitWhenThePatternsHaveMoreThan10000Characters() {
		List<String> expressions = new ArrayList<>(
				Collections.nCopies(10, "'a' matches '" + "a".repeat(1_000) + "'"));
		expressions.add("'a' matches 'b'");
		expressions.add("1 = 2");

		assertThat(errorsOf(withExpressions(expressions))).containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/10/$oc_expr", OUTSIDE_LIMITS, 12));
	}

	/**
	 * The library needs much time for all patterns of the body, and minutes for the ranges. The first 10 patterns are
	 * inside the limits of a workflow, and the examination stops at the next one. The time limit has much space for a slow
	 * computer: it only ends a test that would need minutes.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("expensivePatterns")
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void examineStopsAtTheExpressionAboveTheLimitWhenAlmost5MegabytesOfExpressionsHaveExpensivePatterns(String form,
			String pattern) {
		String expression = "'a' matches '" + pattern + "'";
		int expressions = 4_800_000 / ("{'$oc_expr':''}," + expression).getBytes(UTF_8).length;

		assertThat(errorsOf(withExpressions(Collections.nCopies(expressions, expression)))).containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/10/$oc_expr", OUTSIDE_LIMITS, 12));
	}

	/** The result has space for 100 errors, and the limit of the patterns stops the examination before that. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("expensivePatterns")
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void examineCountsThePatternsOfAnIncorrectExpressionWhenTheErrorIsAfterThem(String form, String pattern) {
		List<Found> errors = errorsOf(
				withExpressions(Collections.nCopies(120, "'a' matches '" + pattern + "' && 1 = 2")));

		assertThat(errors).hasSize(11);
		assertThat(errors.subList(0, 10)).allMatch(error -> error.code().equals(INVALID_EXPRESSION));
		assertThat(errors.getLast()).isEqualTo(
				new Found("request_1", "/draft/nodes/request_1/request/body/10/$oc_expr", OUTSIDE_LIMITS, 12));
	}

	/**
	 * 10 of the first pattern have a size of 49,200, 10 of the second one have a size of 49,980, 10 of the third one have a
	 * size of 45,790, and 10 of the last one have a size of 49,660 and 9,990 characters.
	 */
	static Stream<Arguments> expensivePatterns() {
		return Stream.of(arguments("a long group with a repetition", "(" + "a".repeat(490) + "){10}"),
				arguments("Unicode classes without a repetition", "\\\\pL".repeat(98)),
				arguments("large ranges without a repetition", "(?i)[" + "b-\uFFFF".repeat(7) + "]"),
				arguments("many ranges of letters that have a large and a small form",
						"(?i)[" + "A-\u067F".repeat(331) + "]"));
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

	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAnExpression")
	void examineAndWarningsOfGiveAWarningAtTheTextWhenEachPlaceOfAnExpressionHasAReferenceInAQuotedText(String path,
			String alias, String node) {
		WorkflowBody workflow = body(WorkflowFixture.withNode(alias, node.replace(TEXT, "'{#webhook.body.$.id}'")));

		assertThat(warningsOfTheSaveAndTheRead(workflow))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + path, REFERENCE_IN_QUOTED_TEXT, null));
	}

	/** The quoted text is in each kind of a part of an expression. The last 2 rows have 2 of them and 1 warning. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "'{#'", "'{##global.a}'", "'it\\'s {#global.a}'", "'{#global.a}' orElse 'a'",
			"'a' orElse 'b' orElse '{#global.a}'", "!('{#global.a}' == 'a')", "'a' != '{#global.a}'",
			"'a' !in ['a', ['{#global.a}']]", "lower(concat('a', '{#global.a}'))", "'{#global.a}' exists",
			"'{#global.a}' !empty", "true && false && 'a' like '{#global.a}'", "false || true || '{#global.a}' == 'a'",
			"'{#global.a}' matches 'a'", "'a' matches '{#global.a}'", "'{#global.a}' == '{#global.b}'",
			"'{#webhook.body.$[\"' orElse {#webhook.body.$.id} orElse '{#global.a}'" })
	void examineAndWarningsOfGiveOneWarningWhenAPartOfAnExpressionIsAQuotedTextWithAReference(String expression) {
		WorkflowBody workflow = body(withExpressions(List.of(expression)));

		assertThat(warningsOfTheSaveAndTheRead(workflow)).containsExactly(new Found("request_1",
				"/draft/nodes/request_1/request/body/0/$oc_expr", REFERENCE_IN_QUOTED_TEXT, null));
	}

	/** A quote in a reference starts no quoted text, and the first text of the body is no expression. */
	@Test
	void examineAndWarningsOfGiveOnlyTheWarningOfTheQuotedTextWithAReferenceWhenOtherTextsLookLikeIt() {
		ObjectNode workflow = withExpressions(List.of("{#webhook.body.$['a'].id} == 'a'", "'{ #global.a}' == '#{'",
				"'{' orElse '#global.a}'", "{#global.a} orElse 'none'", "'{#global.a}' == 'a'"));
		((ArrayNode) workflow.at("/draft/nodes/request_1/request/body")).insert(0, "'{#webhook.body.$.id}'");

		assertThat(warningsOfTheSaveAndTheRead(body(workflow))).containsExactly(new Found("request_1",
				"/draft/nodes/request_1/request/body/5/$oc_expr", REFERENCE_IN_QUOTED_TEXT, null));
	}

	/** A stored workflow can have an expression that an earlier check accepted. */
	@Test
	void examineAndWarningsOfGiveNoWarningAtTheIncorrectExpressionWhenAQuotedTextOfItHoldsAReference() {
		WorkflowBody workflow = body(withExpressions(List.of("'{#global.a}' = 2", "'{#global.a}' == 2")));
		Found warning = new Found("request_1", "/draft/nodes/request_1/request/body/1/$oc_expr",
				REFERENCE_IN_QUOTED_TEXT, null);

		CheckResult save = WorkflowRules.examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(workflow);

		assertThat(found(save.errors())).as("the errors of the save").containsExactly(
				new Found("request_1", "/draft/nodes/request_1/request/body/0/$oc_expr", INVALID_EXPRESSION, 14));
		assertThat(found(save.warnings())).as("the warnings of the save").containsExactly(warning);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").containsExactly(warning);
	}

	/** Core does not examine an expression at a place that permits none. */
	@Test
	void examineAndWarningsOfGiveNoWarningWhenTheFullPathQueryAndHeaderAreExpressionsWithAReferenceInAQuotedText() {
		WorkflowBody workflow = body(WorkflowFixture.withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "path": EXPR, "query": EXPR, "header": EXPR } }
				""".replace("EXPR", "{ \"$oc_expr\": \"'{#global.a}'\" }")));
		String request = "/draft/nodes/request_1/request/";

		CheckResult save = WorkflowRules.examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(workflow);

		assertThat(found(save.errors())).as("the errors of the save").containsExactlyInAnyOrder(
				new Found("request_1", request + "path", "expression-not-permitted", null),
				new Found("request_1", request + "query", "expression-not-permitted", null),
				new Found("request_1", request + "header", "expression-not-permitted", null));
		assertThat(found(save.warnings())).as("the warnings of the save").isEmpty();
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").isEmpty();
	}

	/**
	 * A result has 100 warnings or less. A node can have more expressions with this warning than that, and they must
	 * not hide that the OpenCelium user cannot use the connector or a global variable.
	 */
	@Test
	void examineAndWarningsOfKeepTheWarningOfTheConnectorAndTheVariableWhenMoreQuotedTextsThanTheLimitHoldAReference() {
		ObjectNode workflow = WorkflowFixture.withNode("operation_1", """
				{ "type": "operation", "connector": "6f1c2a", "method": "POST", "url": "{url}/tickets",
				  "request": { "header": { "X-Team": "{#global.team}" }, "body": [] } }
				""");
		ArrayNode list = (ArrayNode) workflow.at("/draft/nodes/operation_1/request/body");
		Collections.nCopies(200, "'{#webhook.body.$.id}'")
			.forEach(expression -> list.addObject().put("$oc_expr", expression));
		WorkflowBody stored = body(workflow);
		BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> notUsable = (pathsByName,
				_) -> pathsByName.keySet()
			.stream()
			.collect(Collectors.toMap(Function.identity(), _ -> new VariableFacts(false, false, false, Set.of())));

		CheckResult save = WorkflowRules.examine(stored, nodesOf(stored), _ -> Set.of(), notUsable);
		CheckResult read = WorkflowRules.warningsOf(stored, _ -> Set.of(), notUsable);

		assertThat(found(save.errors())).as("the errors of the save").isEmpty();
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		String node = "/draft/nodes/operation_1";
		for (CheckResult result : List.of(save, read)) {
			assertThat(found(result.warnings())).as("the warnings of the save, and then of the read").hasSize(100)
				.contains(new Found("operation_1", node + "/connector", "connector-not-usable", null),
						new Found("operation_1", node + "/request/header/X-Team", "global-variable-not-usable", null))
				.filteredOn(warning -> warning.code().equals(REFERENCE_IN_QUOTED_TEXT))
				.hasSize(98);
		}
	}

	/**
	 * An earlier check without the limits of the patterns can have accepted the workflow. A read of it must not need
	 * minutes, so it stops at the same expression as a save. The first 10 patterns are inside the limits.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("expensivePatterns")
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void warningsOfStopsAtTheExpressionAboveTheLimitWhenAlmost5MegabytesOfExpressionsHaveExpensivePatterns(String form,
			String pattern) {
		String expression = "'{#a' matches '" + pattern + "'";
		int expressions = 4_800_000 / ("{'$oc_expr':''}," + expression).getBytes(UTF_8).length;

		CheckResult read = WorkflowRules
			.warningsOf(body(withExpressions(Collections.nCopies(expressions, expression))));

		assertThat(found(read.errors())).as("the errors").isEmpty();
		assertThat(found(read.warnings())).as("the warnings")
			.containsExactlyElementsOf(IntStream.range(0, 10)
				.mapToObj(i -> new Found("request_1", "/draft/nodes/request_1/request/body/" + i + "/$oc_expr",
						REFERENCE_IN_QUOTED_TEXT, null))
				.toList());
	}

	private static String ifWith(String condition) {
		return "{ \"type\": \"if\", \"condition\": \"" + condition + "\" }";
	}

	/** @param body the JSON text of the body */
	private static String requestWithBody(String body) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com/tickets\","
				+ " \"request\": { \"body\": " + body + " } }";
	}

	/** A workflow with the expressions in the list of 1 body, so that the rules examine them in this order. */
	private static ObjectNode withExpressions(List<String> expressions) {
		ObjectNode workflow = WorkflowFixture.withNode("request_1", requestWithBody("[]"));
		ArrayNode body = (ArrayNode) workflow.at("/draft/nodes/request_1/request/body");
		expressions.forEach(expression -> body.addObject().put("$oc_expr", expression));
		return workflow;
	}

	/** The nodes of a workflow with 2 patterns, the first one in a condition and the second one in a body. */
	private static Map<String, String> nodesWithPatterns(String first, String second) {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("if_1", ifWith("'a' matches '" + first + "'"));
		nodes.put("request_1", requestWithBody("{ \"$oc_expr\": \"'a' matches '" + second + "'\" }"));
		return nodes;
	}

	private static List<Found> errorsOf(ObjectNode workflow) {
		return found(WorkflowRules.examine(body(workflow)).errors());
	}

	/**
	 * The warnings of a workflow without an error, which a save and a read give in the same way. An IF and a LOOP of
	 * these workflows hold no node, so the result leaves out the warning of an empty block.
	 */
	private static List<Found> warningsOfTheSaveAndTheRead(WorkflowBody workflow) {
		CheckResult save = WorkflowRules.examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(workflow);
		assertThat(found(save.errors())).as("the errors of the save").isEmpty();
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read")
			.containsExactlyInAnyOrderElementsOf(found(save.warnings()));
		return found(save.warnings()).stream().filter(warning -> !warning.code().equals("block-empty")).toList();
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

	/** An error or a warning with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code, Integer position) {

	}

}
