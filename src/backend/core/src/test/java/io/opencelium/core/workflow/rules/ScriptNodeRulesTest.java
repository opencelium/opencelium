package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of a script node: JavaScript code in the necessary field {@code code}, and an object with its inputs in the
 * optional field {@code inputs}. An error has the alias of the node and the JSON Pointer of the incorrect part.
 * <ul>
 * <li>A script has 50 inputs or less. The name of an input has the form of an ID without a hyphen, and it is no reserved
 * word of the strict mode of JavaScript. Another name gives {@code invalid-input-name} at the input.</li>
 * <li>The value of an input is any JSON value. A {@code $oc_expr} object in it is an expression, with the errors of an
 * expression. A script node has no connector, so a placeholder in an expression has no value, and in another text it is
 * only text.</li>
 * <li>The code is no text with references: the rules find no reference, no placeholder and no global variable in it. Code
 * with the characters <code>{#</code> gives the warning {@code reference-in-code}, at a save and at a read of the stored
 * workflow.</li>
 * </ul>
 * {@link ReferenceRulesTest} has the references of an input, and {@link SecretPlaceRulesTest} has a secret global variable
 * in an input. Each workflow has only the node {@code script_1}.
 */
class ScriptNodeRulesTest {

	private static final String ALIAS = "script_1";

	private static final String NODE = "/draft/nodes/" + ALIAS;

	/** The place in a node that a test replaces by the first half of a surrogate pair, a JSON escape. */
	private static final String HALF = "HALF";

	private static final String CODE = ", \"code\": \"return 5;\" }";

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctNodes")
	void examineGivesNoErrorAndNoWarningWhenAScriptNodeIsCorrect(String form, String node) {
		CheckResult result = examine(node);

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(found(result.warnings())).as("the warnings").isEmpty();
	}

	static Stream<Arguments> correctNodes() {
		return Stream.of(arguments("only the code", "{ \"type\": \"script\"" + CODE),
				arguments("each field",
						"{ \"type\": \"script\", \"name\": \"Count\", \"inputs\": { \"limit\": 5 }" + CODE),
				arguments("no input", withInputs("{}")),
				arguments("a value of each JSON type",
						withInputs("""
								{ "text": "open", "number": -1.50, "truth": true, "nothing": null, "list": [ 1, [ "a" ] ],
								  "object": { "a-b": { "class": 1 } }, "empty": "" }
								""")),
				arguments("names with a digit, a low line and capital letters",
						withInputs("{ \"raw_2\": 1, \"Class\": 2, \"newId\": 3 }")),
				arguments("a correct expression",
						withInputs("{ \"limit\": [ { \"$oc_expr\": \"{#webhook.body.$.limit?} orElse 5\" } ] }")),
				arguments("a text that looks like an expression", withInputs("{ \"text\": \"1 = 5 && (\" }")),
				arguments("names that are fields of other nodes",
						withInputs("{ \"condition\": \"1 = 5 && (\", \"items\": \"a\", \"header\": \"b\" }")),
				arguments("a placeholder in a text", withInputs("{ \"token\": \"Bearer {token}\" }")),
				arguments("a code with braces, quotes and white space at its ends", """
						{ "type": "script", "code": "\\n\\tconst a = { b: \\"{token}\\" }; // { #x }\\nreturn `${a.b}`;\\n " }
						"""));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "colour", "language", "url", "request", "condition", "items", "connector" })
	void examineGivesUnknownFieldWhenAScriptNodeHasAnotherField(String field) {
		assertThat(errorsOf("{ \"type\": \"script\", \"" + field + "\": \"a\"" + CODE))
			.containsExactly(new Found(ALIAS, NODE + "/" + field, "unknown-field"));
	}

	@Test
	void examineGivesMissingFieldWhenAScriptNodeHasNoCode() {
		assertThat(errorsOf("{ \"type\": \"script\", \"inputs\": { \"limit\": 5 } }"))
			.containsExactly(new Found(ALIAS, NODE + "/code", "missing-field"));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', textBlock = """
			code   | { "type": "script", "code": 5 }
			code   | { "type": "script", "code": null }
			code   | { "type": "script", "code": [ "return 5;" ] }
			inputs | { "type": "script", "code": "return 5;", "inputs": [ "limit" ] }
			inputs | { "type": "script", "code": "return 5;", "inputs": "limit" }
			inputs | { "type": "script", "code": "return 5;", "inputs": null }
			name   | { "type": "script", "code": "return 5;", "name": 5 }
			""")
	void examineGivesWrongTypeWhenAFieldOfAScriptNodeHasAnotherJsonType(String field, String node) {
		assertThat(errorsOf(node)).containsExactly(new Found(ALIAS, NODE + "/" + field, "wrong-type"));
	}

	/** The error is the one of each other necessary text without the form of its field, for example of a URL. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", " ", "\\n", " \\t\\r\\n " })
	void examineGivesInvalidValueWhenTheCodeHasOnlyWhiteSpace(String code) {
		assertThat(errorsOf("{ \"type\": \"script\", \"code\": \"" + code + "\" }"))
			.containsExactly(new Found(ALIAS, NODE + "/code", "invalid-value"));
	}

	@Test
	void examineGivesOutsideLimitsOnlyWhenTheNameOfAScriptNodeHasMoreThan100Characters() {
		String node = "{ \"type\": \"script\", \"name\": \"NAME\"" + CODE;

		assertThat(errorsOf(node.replace("NAME", "a".repeat(100)))).isEmpty();
		assertThat(errorsOf(node.replace("NAME", "a".repeat(101))))
			.containsExactly(new Found(ALIAS, NODE + "/name", "outside-limits"));
	}

	@Test
	void examineGivesScriptOutsideLimitsOnlyWhenAScriptHasMoreThan50Inputs() {
		assertThat(errorsOf(withInputs(inputs(50)))).isEmpty();
		assertThat(errorsOf(withInputs(inputs(51))))
			.containsExactly(new Found(ALIAS, NODE + "/inputs", "script-outside-limits"));
	}

	/** The second column is the name in a JSON Pointer. An input with the key of an expression is no expression. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			class     | class
			let       | let
			eval      | eval
			arguments | arguments
			my-input  | my-input
			1st       | 1st
			_raw      | _raw
			$raw      | $raw
			$oc_expr  | $oc_expr
			a b       | a b
			größe     | größe
			a/b       | a~1b
			``        | ``
			""")
	void examineGivesInvalidInputNameWhenTheNameOfAnInputIsNoVariableOfTheCode(String name, String step) {
		assertThat(errorsOf(withInputs("{ \"raw\": 1, \"" + name + "\": 2 }")))
			.containsExactly(new Found(ALIAS, NODE + "/inputs/" + step, "invalid-input-name"));
	}

	@Test
	void examineGivesInvalidInputNameOnlyWhenTheNameOfAnInputHasMoreThan100Characters() {
		String longest = "a".repeat(100);

		assertThat(errorsOf(withInputs("{ \"" + longest + "\": 1, \"" + longest + "a\": 2 }")))
			.containsExactly(new Found(ALIAS, NODE + "/inputs/" + longest + "a", "invalid-input-name"));
	}

	/** The position is the index of the incorrect part in the text of the expression. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', nullValues = "none", textBlock = """
			{ "$oc_expr": "{#webhook.body.$.limit} = 5" }              | /$oc_expr          | invalid-expression     | 24
			{ "$oc_expr": "" }                                         | /$oc_expr          | invalid-expression     | 0
			[ 1, { "a/b": { "$oc_expr": "1 == lowercase('A')" } } ]    | /1/a~1b/$oc_expr   | expression-function    | 5
			{ "$oc_expr": "'a' matches '['" }                          | /$oc_expr          | expression-pattern     | 12
			{ "$oc_expr": "1 == {url}" }                               | /$oc_expr          | placeholder-not-usable | 5
			{ "$oc_expr": 5 }                                          | /$oc_expr          | wrong-type             | none
			{ "$oc_expr": "1 == 1", "note": "a" }                      | /note              | unknown-field          | none
			{ "list": [ { "$oc_other": "1 == 1" } ] }                  | /list/0/$oc_other  | unknown-marker         | none
			""")
	void examineGivesTheErrorOfTheExpressionWhenAnInputHasAnIncorrectOne(String input, String path, String code,
			Integer position) {
		CheckResult result = examine(withInputs("{ \"limit\": " + input + " }"));

		assertThat(result.errors()).singleElement()
			.returns(ALIAS, Finding::alias)
			.returns(NODE + "/inputs/limit" + path, Finding::path)
			.returns(code, error -> error.code().code())
			.returns(position, Finding::position);
	}

	/** The database changes such a number and such a text, so core would not give back what the owner sent. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("nodesThatTheDatabaseDoesNotKeep")
	void examineGivesTheErrorOfTheValueWhenTheDatabaseDoesNotKeepIt(String path, String code, String node) {
		assertThat(errorsOf(node)).containsExactly(new Found(ALIAS, NODE + path, code));
	}

	static Stream<Arguments> nodesThatTheDatabaseDoesNotKeep() {
		return Stream.of(
				arguments("/inputs/list/1", "outside-limits",
						withInputs("{ \"list\": [ 1, 12345678901234567890123456789012345 ] }")),
				arguments("/inputs/text", "invalid-value", withInputs("{ \"text\": \"a HALF\" }")),
				arguments("/code", "invalid-value", "{ \"type\": \"script\", \"code\": \"return 'HALF';\" }"));
	}

	/** The name of the second input is incorrect, and its value has an incorrect expression too. */
	@Test
	void examineGivesEachErrorWhenAScriptNodeHasMoreThanOne() {
		assertThat(errorsOf("""
				{ "type": "script", "colour": "red", "inputs": {
				  "limit": "{#getTickets_9.rs.body.$.limit}", "class": { "$oc_expr": "1 = 5" } } }
				""")).containsExactlyInAnyOrder(new Found(ALIAS, NODE + "/colour", "unknown-field"),
				new Found(ALIAS, NODE + "/code", "missing-field"),
				new Found(ALIAS, NODE + "/inputs/limit", "reference-unknown-node"),
				new Found(ALIAS, NODE + "/inputs/class", "invalid-input-name"),
				new Found(ALIAS, NODE + "/inputs/class/$oc_expr", "invalid-expression"));
	}

	/** Each code would have an error if the rules read a reference, an expression or a global variable in it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "return '{#x}';", "return '{#getTickets_9.rs.body.$.id}' + '{#getTickets_9.rs.status}';",
			"return '{#global.limit} {token}';", "// {#", "return '{##x}';" })
	void examineAndWarningsOfGive1WarningAndNoErrorWhenTheCodeHoldsTheStartOfAReference(String code) {
		String node = "{ \"type\": \"script\", \"code\": \"" + code + "\" }";
		Found warning = new Found(ALIAS, NODE + "/code", "reference-in-code");

		CheckResult save = examine(node);
		CheckResult read = WorkflowRules.warningsOf(bodyOf(node));

		assertThat(found(save.errors())).as("the errors of the save").isEmpty();
		assertThat(found(save.warnings())).as("the warnings of the save").containsExactly(warning);
		assertThat(found(read.errors())).as("the errors of the read").isEmpty();
		assertThat(found(read.warnings())).as("the warnings of the read").containsExactly(warning);
	}

	/** Core keeps these names with the workflow, so that it finds the workflows that use a global variable. */
	@Test
	void examineGivesOnlyTheGlobalVariablesOfTheInputsWhenTheCodeNamesOneToo() {
		CheckResult result = examine("""
				{ "type": "script", "code": "return '{#global.other}';", "inputs": {
				  "limit": "At most {#global.limit}", "team": [ { "$oc_expr": "{#global.team.$.name} orElse 'none'" } ] } }
				""");

		assertThat(found(result.errors())).as("the errors").isEmpty();
		assertThat(result.globalVariables()).containsExactly("limit", "team");
	}

	/** @param inputs the JSON text of the inputs */
	private static String withInputs(String inputs) {
		return "{ \"type\": \"script\", \"inputs\": " + inputs + CODE;
	}

	/** The JSON text of correct inputs. */
	private static String inputs(int number) {
		return IntStream.range(0, number)
			.mapToObj(i -> "\"input_" + i + "\": " + i)
			.collect(Collectors.joining(", ", "{ ", " }"));
	}

	private static CheckResult examine(String node) {
		return WorkflowRules.examine(bodyOf(node));
	}

	private static WorkflowBody bodyOf(String node) {
		String workflow = WorkflowFixture.withNode(ALIAS, node).toString().replace(HALF, "\\ud83d");
		return WorkflowBody.parse(workflow.getBytes(UTF_8)).orElseThrow();
	}

	private static List<Found> errorsOf(String node) {
		return found(examine(node).errors());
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
