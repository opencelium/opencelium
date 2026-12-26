package io.opencelium.execution.node;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine;
import io.opencelium.execution.testsupport.fake.FakeRunScriptEngine.Run;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.RunFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A script node fills its inputs with the values of the run, and then it runs its script 1 time:
 * <ul>
 * <li>An input that is only 1 reference or 1 expression keeps its JSON type, also in a list or in an object. With
 * {@code ?}, a missing value gives {@code null}. A placeholder is only text, because a script node has no connector.</li>
 * <li>With 1 incorrect input or more, the script does not start. The node gives the errors of all inputs together, each with
 * its full place in the input, as for a value in a body.</li>
 * <li>The result of the script is the result of the node. A script without a value gives {@code script-failed} at the
 * node.</li>
 * </ul>
 * No error and no text form shows a value. A fake script engine records each run, and it reads no JavaScript.
 */
class ScriptNodeTest {

	private static final String ALIAS = "script_1";

	private static final String NODE = "/draft/nodes/script_1";

	private static final String CODE = "return tickets.length;";

	private static final String TICKETS = "{#getTickets_1.rs.body.$.result}";

	private static final String TITLE = "{#getTickets_1.rs.body.$.title}";

	private static final String TITLE_OR_NULL = "{#getTickets_1.rs.body.$.title?}";

	private static final ScriptOutcome THREE = new ScriptOutcome.Returned("3");

	private final FakeRunScriptEngine engine = FakeRunScriptEngine.thatRuns(THREE);

	@Test
	void executeRunsTheCodeOneTimeWithEachValueAndGivesItsResultWhenEachInputIsCorrect() {
		FakeRunValues values = new FakeRunValues().withValue(TICKETS, valueOf("[ { \"id\": 1 }, { \"id\": 2 } ]"))
			.withValue(TITLE, "Printer")
			.withValue("{#global.limit}", 50);

		ScriptNodeResult result = execute(engine, """
				{ "tickets": "{#getTickets_1.rs.body.$.result}", "limit": "{#global.limit}",
				  "isLimit": { "$oc_expr": "{#global.limit} == 50" }, "text": "Ticket {#getTickets_1.rs.body.$.title}",
				  "filter": { "titles": [ "{#getTickets_1.rs.body.$.title}", 7, true, null ] }, "team": "{team}" }""",
				values);

		assertEquals(new ScriptNodeResult.Done("3"), result);
		assertEquals(List.of(CODE), engine.runs().stream().map(Run::code).toList());
		assertEquals(valueOf("""
				{ "tickets": [ { "id": 1 }, { "id": 2 } ], "limit": 50, "isLimit": true, "text": "Ticket Printer",
				  "filter": { "titles": [ "Printer", 7, true, null ] }, "team": "{team}" }"""), inputsOfTheScript());
	}

	/** A workflow can hold a script node with an empty object of inputs, and also one without this field. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"type\": \"script\", \"code\": \"return 3;\", \"inputs\": {} }",
			"{ \"type\": \"script\", \"code\": \"return 3;\" }" })
	void executeRunsTheCodeWithoutAnInputWhenTheNodeHasNone(String json) {
		ScriptNodeResult result = executeNode(engine, json, List.of(), new FakeRunValues());

		assertEquals(new ScriptNodeResult.Done("3"), result);
		assertEquals(Map.of(), inputsOfTheScript());
	}

	/** A text of the run can look like a reference, a placeholder or an expression, but it is only a value. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.token}", "{team}", "{ \"$oc_expr\": \"1\" }" })
	void executeGivesTheCodeTheTextOfTheRunAsItIsWhenItHasTheFormOfAPartOfTheWorkflow(String text) {
		execute(engine, "{ \"title\": \"" + TITLE + "\" }", new FakeRunValues().withValue(TITLE, text));

		assertEquals(Map.of("title", text), inputsOfTheScript());
	}

	@Test
	void executeGivesTheErrorOfEachInputAndDoesNotRunTheScriptWhen2ValuesAreMissing() {
		FakeRunValues values = new FakeRunValues().withValue("{#global.limit}", 50)
			.withMissing(TITLE, MissingReason.NO_PLACE)
			.withMissing("{#createCI_1.rs.body.$.id}", MissingReason.NOT_EXECUTED);

		ScriptNodeResult result = execute(engine, """
				{ "title": "{#getTickets_1.rs.body.$.title}", "limit": "{#global.limit}",
				  "text": "CI {#createCI_1.rs.body.$.id}" }""", List.of(37), values);

		assertEquals(Set.of(missing("title", MissingReason.NO_PLACE), missing("text", MissingReason.NOT_EXECUTED)),
				withoutMessages(result));
		errorsOf(result).forEach(error -> assertFalse(error.message().isBlank(), "the message at " + error.path()));
		assertEquals(List.of(), engine.runs());
	}

	/** The position counts in the text of the expression, so the path ends with the key of this text. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placesInAnInput")
	void executeGivesTheFullPlaceInTheInputWhenAValueIsMissing(String path, String input, Integer position) {
		ScriptNodeResult result = execute(engine, "{ \"filter\": " + input + " }", List.of(37),
				new FakeRunValues().withMissing(TITLE, MissingReason.NO_PLACE));

		assertEquals(Set.of(missing(path, MissingReason.NO_PLACE, position)), withoutMessages(result));
		assertOnlyError(NODE + "/inputs/" + path, NodeErrorCode.MISSING_VALUE, result);
		assertEquals(List.of(), engine.runs());
	}

	/** Each argument: the path below the inputs, the JSON value of the input {@code filter}, and the position. */
	static Stream<Arguments> placesInAnInput() {
		String expression = "{ \"$oc_expr\": \"concat('CI ', " + TITLE + ")\" }";
		return Stream.of(arguments("filter/1", "[ 7, \"" + TITLE + "\" ]", null),
				arguments("filter/a~1b~0c/title", "{ \"a/b~c\": { \"title\": \"Ticket " + TITLE + "\" } }", null),
				arguments("filter/$oc_expr", expression, 14),
				arguments("filter/titles/1/$oc_expr", "{ \"titles\": [ 7, " + expression + " ] }", 14));
	}

	@Test
	void executeGivesTheCodeNullWhenAValueIsMissingAndTheReferencePermitsIt() {
		FakeRunValues values = new FakeRunValues().withMissing(TITLE_OR_NULL, MissingReason.NO_PLACE);

		ScriptNodeResult result = execute(engine, """
				{ "title": "{#getTickets_1.rs.body.$.title?}", "titles": [ "{#getTickets_1.rs.body.$.title?}" ] }""",
				values);

		assertEquals(new ScriptNodeResult.Done("3"), result);
		assertEquals(valueOf("{ \"title\": null, \"titles\": [ null ] }"), inputsOfTheScript());
	}

	@Test
	void executeGivesTheCodeTheIdAsATextWhenJavaScriptWouldChangeItsLastDigit() {
		execute(engine, "{ \"id\": \"" + TITLE + "\", \"ids\": [ \"" + TITLE + "\", 9007199254740991 ] }",
				new FakeRunValues().withValue(TITLE, valueOf("9007199254740993")));

		assertEquals(valueOf("{ \"id\": \"9007199254740993\", \"ids\": [ \"9007199254740993\", 9007199254740991 ] }"),
				inputsOfTheScript());
	}

	/** The number has 6 characters in the response, and its text has 1,001 digits. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "1E1000", "-1E1000", "[ 1, { \"id\": 1E1000 } ]" })
	void executeGivesIncorrectValueAndDoesNotRunTheScriptWhenANumberHasMoreThan1000Digits(String value) {
		ScriptNodeResult result = execute(engine, "{ \"id\": \"" + TITLE + "\", \"limit\": 50 }",
				new FakeRunValues().withValue(TITLE, valueOf(value)));

		assertEquals(List.of(NODE + "/inputs/id INCORRECT_VALUE"), placesOf(result));
		assertEquals(List.of(), engine.runs());
	}

	/** The path ends at the reference. The names after it come from a response, and each reader of the run sees the path. */
	@Test
	void executeGivesTheFullPlaceInTheInputAndNoNameOfTheValueWhenANumberHasMoreThan1000Digits() {
		ScriptNodeResult result = execute(engine, "{ \"filter\": { \"ids\": [ 7, \"" + TITLE + "\" ] }, \"limit\": 50 }",
				new FakeRunValues().withValue(TITLE, valueOf("{ \"" + HIDDEN + "\": [ 1E1000, 1E1000 ] }")));

		assertEquals(List.of(NODE + "/inputs/filter/ids/1 INCORRECT_VALUE"), placesOf(result));
		errorsOf(result).forEach(error -> assertFalse(error.message().contains(HIDDEN), error.message()));
		assertEquals(List.of(), engine.runs());
	}

	@Test
	void executeGivesScriptFailedAtTheNodeWhenTheScriptGivesNoValue() {
		FakeRunScriptEngine failing = FakeRunScriptEngine.thatRuns(new ScriptOutcome.Failed());

		ScriptNodeResult result = execute(failing, "{ \"title\": \"" + TITLE + "\" }", List.of(37),
				new FakeRunValues().withValue(TITLE, HIDDEN));

		assertOnlyError(NODE, NodeErrorCode.SCRIPT_FAILED, result);
		assertEquals(Set.of(new NodeError(ALIAS, List.of(37), NODE, NodeErrorCode.SCRIPT_FAILED, null, null, "")),
				withoutMessages(result));
	}

	/** The engine keeps only the values that a node names here. The text in the code is no reference. */
	@Test
	void referencesNameEachReferenceOfTheInputsWhenTheCodeHasATextWithTheSameForm() {
		PreparedScriptNode prepared = actionWith(engine).prepare(node(ALIAS, """
				{ "type": "script", "code": "return '{#getTeam_1.rs.body}';",
				  "inputs": { "tickets": "{#getTickets_1.rs.body.$.result}",
				              "filter": { "titles": [ "Ticket {#getTickets_1.rs.body.$.title?}" ] },
				              "limit": { "$oc_expr": "{#global.limit} orElse {#script_2.result.$.open}" } } }"""));

		assertEquals(
				Set.of(RunFixture.read(TICKETS), RunFixture.read(TITLE_OR_NULL), RunFixture.read("{#global.limit}"),
						RunFixture.read("{#script_2.result.$.open}")),
				new LinkedHashSet<>(prepared.references()));
	}

	/** A log line shows a value of Java in its text form. */
	@Test
	void toStringShowsNoPartOfTheCodeOfAnInputOrOfTheResultWhenANodeIsDone() {
		ScriptNodeAction action = actionWith(FakeRunScriptEngine.thatRuns(new ScriptOutcome.Returned(jsonOf(HIDDEN))));
		PreparedScriptNode prepared = action.prepare(node(ALIAS,
				"{ \"type\": \"script\", \"code\": \"return 'hidden4711';\", \"inputs\": { \"title\": \"hidden4711\" } }"));

		ScriptNodeResult result = action.execute(prepared, List.of(), new FakeRunValues());

		assertEquals(new ScriptNodeResult.Done(jsonOf(HIDDEN)), result);
		assertAll(() -> assertFalse(prepared.toString().contains(HIDDEN), "the prepared node"),
				() -> assertFalse(result.toString().contains(HIDDEN), "the result"));
	}

	private static ScriptNodeAction actionWith(FakeRunScriptEngine engine) {
		return new ScriptNodeAction(CalculationFixture.calculation(), new ScriptRunner(engine, new ScriptLimits(5, 128)));
	}

	private static ScriptNodeResult execute(FakeRunScriptEngine engine, String inputs, RunValues values) {
		return execute(engine, inputs, List.of(), values);
	}

	/**
	 * Prepares a script node with the code {@value #CODE}, and executes it 1 time.
	 *
	 * @param inputs the JSON object with the inputs of the node, as the workflow holds it
	 */
	private static ScriptNodeResult execute(FakeRunScriptEngine engine, String inputs, List<Integer> round,
			RunValues values) {
		return executeNode(engine, "{ \"type\": \"script\", \"code\": \"" + CODE + "\", \"inputs\": " + inputs + " }",
				round, values);
	}

	/** @param json the node as the workflow holds it */
	private static ScriptNodeResult executeNode(FakeRunScriptEngine engine, String json, List<Integer> round,
			RunValues values) {
		ScriptNodeAction action = actionWith(engine);
		return action.execute(action.prepare(node(ALIAS, json)), round, values);
	}

	/** @return the inputs that the code gets in its only run */
	private Object inputsOfTheScript() {
		assertEquals(1, engine.runs().size(), "the runs of the script");
		return valueOf(engine.runs().getFirst().inputs());
	}

	private static NodeError missing(String input, MissingReason reason) {
		return missing(input, reason, null);
	}

	private static NodeError missing(String path, MissingReason reason, Integer position) {
		return new NodeError(ALIAS, List.of(37), NODE + "/inputs/" + path, NodeErrorCode.MISSING_VALUE, reason, position,
				"");
	}

	private static Set<NodeError> withoutMessages(ScriptNodeResult result) {
		return new LinkedHashSet<>(errorsOf(result).stream()
			.map(error -> new NodeError(error.alias(), error.round(), error.path(), error.code(), error.reason(),
					error.position(), ""))
			.toList());
	}

}
