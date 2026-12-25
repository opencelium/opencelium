package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The places of a script in a field of a node. Such a script is an object with only the key {@code $oc_script}, whose
 * value has the necessary field {@code code} and the optional field {@code inputs}.
 * <ul>
 * <li>The script can be the full URL, the condition of an IF, the items of a LOOP, 1 path parameter, 1 query parameter, 1
 * header, the full body, and a value in the body. It can also be an element of a list or a value of an object in a path
 * parameter, a query parameter or a header. At each of these places, it has the rules of a script node for its code and
 * for its inputs, and each error 1 time.</li>
 * <li>An object with the keys {@code $oc_script} and {@code $oc_expr} is a script with an unknown field, and its
 * expression has no other error.</li>
 * <li>An input of a script holds no other script, at each depth. The object there gives {@code script-not-permitted}, also
 * in a script node.</li>
 * <li>The code is no text with references, also at these places: only an input names a global variable. Code with the
 * characters <code>{#</code> gives the warning {@code reference-in-code}.</li>
 * <li>In a connector operation, a text of an input with a placeholder gives the warning
 * {@code placeholder-in-script-input}, because a run gives no value to it. An expression gives the value of a public item,
 * so a placeholder in an expression gives no such warning. In each other node, a placeholder is only a text.</li>
 * </ul>
 * A save and a read of the stored workflow give the same warnings. {@link RequestRulesTest} has the places in a request
 * that permit no script, and {@link SecretPlaceRulesTest} has a secret global variable in an input. Each workflow has only 1
 * node.
 */
class ScriptPlaceRulesTest {

	/** The place in a node of {@link #places()} that a test replaces by the JSON text of a value. */
	private static final String VALUE = "VALUE";

	private static final String SMALL_SCRIPT = "{ \"$oc_script\": { \"code\": \"return 5;\" } }";

	private static final String NOT_PERMITTED = "script-not-permitted";

	/** An IF and a LOOP of these workflows hold no node, which gives a warning of its own. */
	private static final String BLOCK_EMPTY = "block-empty";

	/** Each argument: the JSON Pointer of the place in its node, the alias of the node, and the node. */
	static Stream<Arguments> places() {
		return Stream.concat(placesInAnOperation(), Stream.of(
				arguments("/url", "request_1", "{ \"type\": \"request\", \"method\": \"GET\", \"url\": VALUE }"),
				arguments("/condition", "if_1", "{ \"type\": \"if\", \"condition\": VALUE }"),
				arguments("/items", "loop_1", "{ \"type\": \"loop\", \"items\": VALUE, \"concurrency\": 2 }"),
				arguments("/request/path/id", "request_1",
						request("{ \"path\": { \"id\": VALUE } }").replace("/tickets", "/tickets/:id")),
				arguments("/request/path/id/0", "request_1",
						request("{ \"path\": { \"id\": [ VALUE ] } }").replace("/tickets", "/tickets/:id")),
				arguments("/request/query/state", "request_1", request("{ \"query\": { \"state\": VALUE } }")),
				arguments("/request/header/X-State", "request_1", request("{ \"header\": { \"X-State\": VALUE } }")),
				arguments("/request/header/X-State/a", "request_1",
						request("{ \"header\": { \"X-State\": { \"a\": VALUE } } }")),
				arguments("/request/body", "request_1", request("{ \"body\": VALUE }")),
				arguments("/request/body/list/1/a~1b", "request_1",
						request("{ \"body\": { \"list\": [ 1, { \"a/b\": VALUE } ] } }"))));
	}

	/** The node with the header {@code Content-Type} also has a readable media type in its field {@code contentType}. */
	static Stream<Arguments> placesInAnOperation() {
		return Stream.of(
				arguments("/url", "operation_1", """
						{ "type": "operation", "connector": "6f1c2a", "method": "GET", "url": VALUE,
						  "request": { "path": {}, "query": { "state": "new" } } }
						"""),
				arguments("/request/path/id", "operation_1", """
						{ "type": "operation", "connector": "6f1c2a", "method": "GET", "url": "{url}/tickets/:id",
						  "request": { "path": { "id": VALUE } } }
						"""),
				arguments("/request/query/state", "operation_1", operation("{ \"query\": { \"state\": VALUE } }")),
				arguments("/request/query/tag/1", "operation_1",
						operation("{ \"query\": { \"tag\": [ \"a\", VALUE ] } }")),
				arguments("/request/header/Content-Type", "operation_1", """
						{ "type": "operation", "connector": "6f1c2a", "method": "POST", "url": "{url}/tickets",
						  "contentType": "application/json", "request": { "header": { "Content-Type": VALUE }, "body": {} } }
						"""),
				arguments("/request/body/Phone", "operation_1",
						operation("{ \"body\": { \"Open\": true, \"Phone\": VALUE } }")));
	}

	/**
	 * The first input has a reference, the second one has an expression, and the last one has other JSON values. The braces
	 * in the code look like a placeholder.
	 */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("places")
	void examineAndWarningsOfGiveNothingWhenAPlaceHoldsACorrectScript(String path, String alias, String node) {
		String withEachField = """
				{ "$oc_script": {
				  "inputs": { "state": "{#webhook.body.$.state}", "limit": { "$oc_expr": "{#global.limit} orElse 5" },
				    "list": [ 1.50, true, null, "", { "a-b": { "class": "{##x} = 5" } } ] },
				  "code": "\\n\\tconst a = { b: state };\\nreturn `${a.b} {token}`;\\n " } }
				""";

		for (String script : List.of(withEachField, SMALL_SCRIPT,
				"{ \"$oc_script\": { \"inputs\": {}, \"code\": \"return 5;\" } }")) {
			WorkflowBody workflow = bodyOf(alias, node, script);

			assertThat(found(WorkflowRules.examine(workflow).errors())).as("the errors of the script %s", script).isEmpty();
			assertThat(warningsOfTheSaveAndTheRead(workflow)).as("the warnings of the script %s", script).isEmpty();
		}
	}

	@ParameterizedTest(name = "{1} {0}: {2} in {3}")
	@MethodSource("placesWithAnIncorrectScript")
	void examineGivesTheErrorOfTheFieldWhenAScriptAtAPlaceIsIncorrect(String errorPath, String alias, String code,
			String script, String node) {
		assertThat(errorsOf(bodyOf(alias, node, script)))
			.containsExactly(new Found(alias, "/draft/nodes/" + alias + errorPath, code));
	}

	static Stream<Arguments> placesWithAnIncorrectScript() {
		String[][] scripts = {
				{ "/$oc_script/code", "missing-field", "{ \"$oc_script\": { \"inputs\": { \"limit\": 5 } } }" },
				{ "/$oc_script/code", "missing-field", "{ \"$oc_script\": {} }" },
				{ "/$oc_script/code", "wrong-type", "{ \"$oc_script\": { \"code\": 5 } }" },
				{ "/$oc_script/code", "wrong-type",
						"{ \"$oc_script\": { \"code\": { \"$oc_expr\": \"'return 5;'\" } } }" },
				{ "/$oc_script/inputs", "wrong-type",
						"{ \"$oc_script\": { \"code\": \"return 5;\", \"inputs\": [ \"limit\" ] } }" },
				{ "/$oc_script/name", "unknown-field",
						"{ \"$oc_script\": { \"code\": \"return 5;\", \"name\": \"Count\" } }" },
				{ "/$oc_script", "wrong-type", "{ \"$oc_script\": \"return 5;\" }" },
				{ "/$oc_script", "wrong-type", "{ \"$oc_script\": null }" },
				{ "/$oc_script", "wrong-type", "{ \"$oc_script\": [ { \"code\": \"return 5;\" } ] }" },
				{ "/note", "unknown-field", "{ \"$oc_script\": { \"code\": \"return 5;\" }, \"note\": \"a\" }" } };
		return places().map(Arguments::get)
			.flatMap(place -> Stream.of(scripts)
				.map(script -> arguments(place[0] + script[0], place[1], script[1], script[2], place[2])));
	}

	/** Each part has 1 error, although the rules of a body and the rules of a script both read a script in a body. */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("places")
	void examineGivesEachErrorOneTimeWhenAScriptAtAPlaceBreaksMoreThanOneRule(String path, String alias, String node) {
		String script = """
				{ "$oc_script": { "colour": "red", "code": " \\n", "inputs": {
				  "class": 1, "raw": "{#getTickets_9.rs.body.$.phone}", "limit": { "$oc_expr": "1 = 5" },
				  "big": [ 12345678901234567890123456789012345 ] } } }
				""";
		String place = "/draft/nodes/" + alias + path + "/$oc_script";

		assertThat(errorsOf(bodyOf(alias, node, script))).containsExactlyInAnyOrder(
				new Found(alias, place + "/colour", "unknown-field"), new Found(alias, place + "/code", "invalid-value"),
				new Found(alias, place + "/inputs/class", "invalid-input-name"),
				new Found(alias, place + "/inputs/raw", "reference-unknown-node"),
				new Found(alias, place + "/inputs/limit/$oc_expr", "invalid-expression"),
				new Found(alias, place + "/inputs/big/0", "outside-limits"));
	}

	/** The expression does not follow the language, which gives an error only when the rules read it as an expression. */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("places")
	void examineGivesOnlyUnknownFieldAtTheExpressionWhenAnObjectAtAPlaceHasTheKeysOfAScriptAndOfAnExpression(String path,
			String alias, String node) {
		String script = "\"$oc_script\": { \"code\": \"return 5;\" }";
		String expression = "\"$oc_expr\": \"1 = 5\"";
		Found error = new Found(alias, "/draft/nodes/" + alias + path + "/$oc_expr", "unknown-field");

		assertThat(errorsOf(bodyOf(alias, node, "{ " + script + ", " + expression + " }"))).as("the script first")
			.containsExactly(error);
		assertThat(errorsOf(bodyOf(alias, node, "{ " + expression + ", " + script + " }"))).as("the expression first")
			.containsExactly(error);
	}

	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("places")
	void examineGivesScriptOutsideLimitsOnlyWhenAScriptAtAPlaceHasMoreThan50Inputs(String path, String alias,
			String node) {
		assertThat(errorsOf(bodyOf(alias, node, withInputs(inputs(50))))).isEmpty();
		assertThat(errorsOf(bodyOf(alias, node, withInputs(inputs(51))))).containsExactly(
				new Found(alias, "/draft/nodes/" + alias + path + "/$oc_script/inputs", "script-outside-limits"));
	}

	/** The inner script is correct, so only its place has an error. */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesOfAnInput")
	void examineGivesOnlyScriptNotPermittedAtTheInnerScriptWhenAnInputHoldsAScript(String input, String alias,
			String node) {
		String place = "/draft/nodes/" + alias + input;

		assertThat(errorsOf(bodyOf(alias, node, SMALL_SCRIPT))).as("the script as the value of the input")
			.containsExactly(new Found(alias, place, NOT_PERMITTED));
		assertThat(errorsOf(bodyOf(alias, node, "[ 1, { \"a/b\": " + SMALL_SCRIPT + " } ]")))
			.as("the script in the value of the input")
			.containsExactly(new Found(alias, place + "/1/a~1b", NOT_PERMITTED));
	}

	/** The input {@code raw} of a script node, and of a script at each place. */
	static Stream<Arguments> placesOfAnInput() {
		String script = withInputs("{ \"raw\": VALUE }");
		return Stream.concat(
				Stream.of(arguments("/inputs/raw", "script_1",
						"{ \"type\": \"script\", \"inputs\": { \"raw\": VALUE }, \"code\": \"return raw;\" }")),
				places().map(Arguments::get)
					.map(place -> arguments(place[0] + "/$oc_script/inputs/raw", place[1],
							((String) place[2]).replace(VALUE, script))));
	}

	/** The connector has the public item {@code url} only, and an IF, a LOOP and a raw request have no connector. */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("places")
	void examineNewGivesPlaceholderNotUsableWithThePositionWhenAnExpressionOfAnInputNamesNoPublicItem(String path,
			String alias, String node) {
		WorkflowBody workflow = bodyOf(alias, node, withInputs("{ \"key\": { \"$oc_expr\": \"1 == {apiKey}\" } }"));

		CheckResult result = WorkflowRules.examineNew(workflow, UnaryOperator.identity(),
				ScriptPlaceRulesTest::publicItems, GlobalVariableRules::eachUsable);

		assertThat(result.errors()).singleElement()
			.returns(alias, Finding::alias)
			.returns("/draft/nodes/" + alias + path + "/$oc_script/inputs/key/$oc_expr", Finding::path)
			.returns("placeholder-not-usable", error -> error.code().code())
			.returns(5, Finding::position);
	}

	/**
	 * The code would have an error if the rules read a reference in it. Core keeps the names of the global variables with
	 * the workflow, so that it finds the workflows that use one.
	 */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("places")
	void examineAndWarningsOfGiveOnlyTheWarningOfTheCodeWhenItHoldsTheStartOfAReference(String path, String alias,
			String node) {
		WorkflowBody workflow = bodyOf(alias, node, """
				{ "$oc_script": { "inputs": { "limit": "{#global.limit}", "team": { "$oc_expr": "{#global.team}" } },
				  "code": "return '{#x} {#getTickets_9.rs.status} {#global.other} {token}';" } }
				""");

		CheckResult save = WorkflowRules.examine(workflow);

		assertThat(found(save.errors())).as("the errors of the save").isEmpty();
		assertThat(save.globalVariables()).as("the global variables of the workflow").containsExactly("limit", "team");
		assertThat(warningsOfTheSaveAndTheRead(workflow)).containsExactly(
				new Found(alias, "/draft/nodes/" + alias + path + "/$oc_script/code", "reference-in-code"));
	}

	/** A text with 2 placeholders has 1 warning. No item of a connector has the second name. */
	@ParameterizedTest(name = "{1} {0}")
	@MethodSource("placesInAnOperation")
	void examineAndWarningsOfGiveAWarningAtTheTextWhenAnInputInAnOperationHoldsAPlaceholder(String path, String alias,
			String node) {
		WorkflowBody workflow = bodyOf(alias, node, withInputs("""
				{ "token": "{token}", "list": [ "a", { "a/b": "Bearer {no-such.item} of {url}" } ], "limit": 5 }
				"""));
		String inputs = "/draft/nodes/" + alias + path + "/$oc_script/inputs";

		assertThat(errorsOf(workflow)).as("the errors of the save").isEmpty();
		assertThat(warningsOfTheSaveAndTheRead(workflow)).containsExactlyInAnyOrder(
				new Found(alias, inputs + "/token", "placeholder-in-script-input"),
				new Found(alias, inputs + "/list/1/a~1b", "placeholder-in-script-input"));
	}

	/**
	 * An expression, an escaped brace, a name with a space, no name, a reference, a reference with braces in its path, and an
	 * escaped reference.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"$oc_expr\": \"{url}\" }", "{ \"$oc_expr\": \"'Bearer {token}'\" }", "\"\\\\{token}\"",
			"\"{my token}\"", "\"{}\"", "\"{#webhook.body.$.token}\"", "\"{#webhook.body.$['{token}']}\"",
			"\"{##token}\"" })
	void examineAndWarningsOfGiveNoWarningWhenAnInputInAnOperationHoldsNoPlaceholderOutsideAnExpression(String input) {
		WorkflowBody workflow = bodyOf("operation_1", operation("{ \"body\": { \"Phone\": VALUE } }"),
				withInputs("{ \"token\": " + input + " }"));

		assertThat(errorsOf(workflow)).as("the errors of the save").isEmpty();
		assertThat(warningsOfTheSaveAndTheRead(workflow)).isEmpty();
	}

	@Test
	void examineAndWarningsOfGiveNoWarningWhenAnInputInANodeWithoutAConnectorHoldsAPlaceholder() {
		String script = withInputs("{ \"token\": \"Bearer {token}\" }");

		places().map(Arguments::get).filter(place -> !place[1].equals("operation_1")).forEach(place -> {
			WorkflowBody workflow = bodyOf((String) place[1], (String) place[2], script);

			assertThat(errorsOf(workflow)).as("the errors with a script at %s of %s", place[0], place[1]).isEmpty();
			assertThat(warningsOfTheSaveAndTheRead(workflow)).as("the warnings with a script at %s of %s", place[0], place[1])
				.isEmpty();
		});
	}

	/** As the connector feature does, the answer has only the names of the question that are public items: {@code url}. */
	private static Map<String, Set<String>> publicItems(Map<String, Set<String>> namesByConnector) {
		return namesByConnector.entrySet()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey,
					names -> names.getValue().stream().filter("url"::equals).collect(Collectors.toSet())));
	}

	/** @param request the JSON text of the field {@code request} */
	private static String request(String request) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://api.example.com/tickets\","
				+ " \"request\": " + request + " }";
	}

	/** @param request the JSON text of the field {@code request} */
	private static String operation(String request) {
		return "{ \"type\": \"operation\", \"connector\": \"6f1c2a\", \"method\": \"POST\", \"url\": \"{url}/tickets\","
				+ " \"request\": " + request + " }";
	}

	/** @param inputs the JSON text of the inputs of a script in a field */
	private static String withInputs(String inputs) {
		return "{ \"$oc_script\": { \"inputs\": " + inputs + ", \"code\": \"return 5;\" } }";
	}

	/** The JSON text of correct inputs. */
	private static String inputs(int number) {
		return IntStream.range(0, number)
			.mapToObj(i -> "\"input_" + i + "\": " + i)
			.collect(Collectors.joining(", ", "{ ", " }"));
	}

	/** @param value the JSON text of the value at the place {@value #VALUE} of the node */
	private static WorkflowBody bodyOf(String alias, String node, String value) {
		return WorkflowBody
			.parse(WorkflowFixture.withNode(alias, node.replace(VALUE, value)).toString().getBytes(UTF_8))
			.orElseThrow();
	}

	private static List<Found> errorsOf(WorkflowBody workflow) {
		return found(WorkflowRules.examine(workflow).errors());
	}

	/** The warnings of a save, which a read of the stored workflow gives too. A read gives no error. */
	private static List<Found> warningsOfTheSaveAndTheRead(WorkflowBody workflow) {
		CheckResult save = WorkflowRules.examine(workflow);
		CheckResult read = WorkflowRules.warningsOf(workflow);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read")
			.containsExactlyInAnyOrderElementsOf(found(save.warnings()));
		return found(save.warnings()).stream().filter(warning -> !warning.code().equals(BLOCK_EMPTY)).toList();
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
