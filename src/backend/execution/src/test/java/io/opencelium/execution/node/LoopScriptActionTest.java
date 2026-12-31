package io.opencelium.execution.node;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptOutcome.Limit;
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
import static io.opencelium.execution.testsupport.fixture.JsonFixture.listsInEachOther;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.textOfListsInEachOther;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.scriptOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withCalculationLimits;
import static java.time.ZoneOffset.UTC;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoopScriptActionTest {

	private static final String ALIAS = "loop_2";

	private static final String SCRIPT = "/draft/nodes/loop_2/items/$oc_script";

	/// The script runner drops an error line that is not in the code, so an error in line 3 needs a code with 3 lines.
	private static final String CODE = "const ticket = 'hidden4711';\n\nreturn tickets;";

	private static final String TICKETS = "{#getTickets_1.rs.body.$.result}";

	private static final String LIMIT = "{#global.limit}";

	private static final List<Integer> OUTER_ROUND = List.of(37);

	/// A small text with 1,000,000 lists: its value needs more than 10 MB.
	private static final String MANY_LISTS = "[" + "[],".repeat(1_000_000) + "\"hidden4711\"]";

	/// A text of the list can look like a reference, but it is only a value.
	@Test
	void executeRunsTheCodeOneTimeWithEachValueAndGivesEachElementWhenTheScriptReturnsAList() {
		String list = "[{\"id\":7},null,\"{#global.limit}\",[],7]";
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning(list);

		LoopScriptResult result = execute(engine, """
				{ "tickets": "{#getTickets_1.rs.body.$.result}", "isLimit": { "$oc_expr": "{#global.limit} == 50" } }""",
				new FakeRunValues().withValue(TICKETS, valueOf("[ { \"id\": 7 }, { \"id\": 8 } ]")).withValue(LIMIT, 50));

		assertItems(list, result);
		assertEquals(List.of(CODE), engine.runs().stream().map(Run::code).toList());
		assertEquals(valueOf("{ \"tickets\": [ { \"id\": 7 }, { \"id\": 8 } ], \"isLimit\": true }"),
				valueOf(engine.runs().getFirst().inputs()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[]", "null" })
	void executeGivesAnEmptyListWhenTheScriptReturnsAnEmptyListOrNull(String returned) {
		assertItems("[]", execute(new ScriptOutcome.Returned(returned)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"hidden4711\"", "\"\"", "\"[1, 2]\"", "0", "true", "{}", "{ \"hidden4711\": [ 1, 2 ] }" })
	void executeGivesWrongResultThatNamesAListWhenTheScriptReturnsAnotherValue(String returned) {
		LoopScriptResult result = execute(new ScriptOutcome.Returned(returned));

		assertOnlyError(SCRIPT, NodeErrorCode.WRONG_RESULT, result);
		assertEquals(error(NodeErrorCode.WRONG_RESULT, null, null), withoutMessage(result));
		assertMessageHas("list", result);
	}

	/// The usual cause is a code without `return`, so the message must tell which value is necessary.
	@Test
	void executeGivesWrongResultThatNamesAListWhenTheScriptGivesNoValue() {
		LoopScriptResult result = execute(new ScriptOutcome.WrongResult());

		assertOnlyError(SCRIPT, NodeErrorCode.WRONG_RESULT, result);
		assertEquals(error(NodeErrorCode.WRONG_RESULT, null, null), withoutMessage(result));
		assertMessageHas("list", result);
	}

	@ParameterizedTest(name = "{0} in line {1}")
	@CsvSource(nullValues = "null", value = { "TypeError, 3", "RangeError, null" })
	void executeGivesScriptFailedWithTheErrorNameAndTheLineWhenTheCodeStopsWithAnError(String name, Integer line) {
		LoopScriptResult result = execute(new ScriptOutcome.Failed(name, line));

		assertOnlyError(SCRIPT, NodeErrorCode.SCRIPT_FAILED, result);
		assertEquals(error(NodeErrorCode.SCRIPT_FAILED, line, name), withoutMessage(result));
	}

	/// The last limit is the one of the process, and no setting changes it.
	@ParameterizedTest(name = "{0}")
	@CsvSource({ "TIME, 45, runs.max-script-seconds", "MEMORY, 256, runs.max-script-memory-mb",
			"PROCESS_MEMORY, 96, process" })
	void executeGivesAboveLimitWithTheLimitWhenTheScriptIsAboveIt(Limit limit, int value, String cause) {
		LoopScriptResult result = execute(new ScriptOutcome.AboveLimit(limit, value));

		assertOnlyError(SCRIPT, NodeErrorCode.ABOVE_LIMIT, result);
		assertEquals(error(NodeErrorCode.ABOVE_LIMIT, null, null), withoutMessage(result));
		assertMessageHas(cause, result);
		assertMessageHas(String.valueOf(value), result);
	}

	@Test
	void executeGivesTheListWhenItHas1000LevelsAndAboveLimitWhenItHas1001() {
		LoopScriptResult atTheLimit = execute(new ScriptOutcome.Returned(textOfListsInEachOther(1_000)));
		LoopScriptResult aboveTheLimit = execute(new ScriptOutcome.Returned(textOfListsInEachOther(1_001)));

		assertEquals(listsInEachOther(1_000), assertInstanceOf(LoopScriptResult.Items.class, atTheLimit).list());
		assertOnlyError(SCRIPT, NodeErrorCode.ABOVE_LIMIT, aboveTheLimit);
		assertEquals(error(NodeErrorCode.ABOVE_LIMIT, null, null), withoutMessage(aboveTheLimit));
	}

	@Test
	void executeGivesAboveLimitWithThePossibleCausesWhenTheListNeedsMoreMemoryThanACalculationCanHave() {
		LoopScriptAction action = actionWith(FakeRunScriptEngine.returning(MANY_LISTS));
		NodeInput withLittleMemory = withCalculationLimits(node(ALIAS, aLoopWith(scriptOf(CODE))),
				new CalculationLimits(10, 5));

		LoopScriptResult result = action.execute(action.prepare(withLittleMemory), OUTER_ROUND, new FakeRunValues());

		assertOnlyError(SCRIPT, NodeErrorCode.ABOVE_LIMIT, result);
		assertEquals(error(NodeErrorCode.ABOVE_LIMIT, null, null), withoutMessage(result));
		assertMessageHas("too many levels", result);
		assertMessageHas("too many digits", result);
		assertMessageHas("more memory or more time", result);
	}

	/// JSON permits the number, but no number of the engine has such an exponent.
	@Test
	void executeGivesWrongResultWhenTheEngineCannotKeepTheExponentOfANumberInTheList() {
		LoopScriptResult result = execute(new ScriptOutcome.Returned("[1e99999999999]"));

		assertOnlyError(SCRIPT, NodeErrorCode.WRONG_RESULT, result);
		assertEquals(error(NodeErrorCode.WRONG_RESULT, null, null), withoutMessage(result));
	}

	@Test
	void executeGivesTheErrorOfEachInputAndDoesNotRunTheScriptWhen2ValuesAreMissing() {
		FakeRunScriptEngine engine = FakeRunScriptEngine.returning("[1]");

		LoopScriptResult result = execute(engine, """
				{ "tickets": "{#getTickets_1.rs.body.$.result}", "limit": 5,
				  "filter": { "a/b": [ 1, { "$oc_expr": "{#global.limit} > 5" } ] } }""",
				new FakeRunValues().withMissing(TICKETS, MissingReason.NO_PLACE)
					.withMissing(LIMIT, MissingReason.NO_PLACE));

		assertEquals(Set.of(SCRIPT + "/inputs/tickets MISSING_VALUE", SCRIPT + "/inputs/filter/a~1b/1/$oc_expr MISSING_VALUE"),
				Set.copyOf(placesOf(result)));
		errorsOf(result).forEach(error -> assertAll(() -> assertEquals(ALIAS, error.alias()),
				() -> assertEquals(OUTER_ROUND, error.round()), () -> assertFalse(error.message().isBlank())));
		assertEquals(List.of(), engine.runs(), "the scripts that started");
	}

	/// The engine keeps only the values that a node names here. The text in the code is no reference.
	@Test
	void referencesNameEachReferenceOfTheInputsWhenTheCodeHasATextWithTheSameForm() {
		PreparedLoopScript prepared = actionWith(FakeRunScriptEngine.returning("[]"))
			.prepare(node(ALIAS, aLoopWith(scriptOf("return '{#getTeam_1.rs.body}';", """
					{ "tickets": "{#getTickets_1.rs.body.$.result}",
					  "limit": { "$oc_expr": "{#global.limit} orElse {#loop_1.item.$.limit}" } }"""))));

		assertEquals(Set.of(RunFixture.read(TICKETS), RunFixture.read(LIMIT), RunFixture.read("{#loop_1.item.$.limit}")),
				Set.copyOf(prepared.references()));
	}

	/// A log line shows a value of Java in its text form.
	@Test
	void toStringShowsNoPartOfTheCodeOfAnInputOrOfTheListWhenTheScriptReturnsAList() {
		LoopScriptAction action = actionWith(FakeRunScriptEngine.returning(jsonOf(List.of(HIDDEN))));
		PreparedLoopScript prepared = action
			.prepare(node(ALIAS, aLoopWith(scriptOf(CODE, "{ \"title\": \"hidden4711\" }"))));

		LoopScriptResult result = action.execute(prepared, OUTER_ROUND, new FakeRunValues());

		assertItems("[\"hidden4711\"]", result);
		assertAll(() -> assertFalse(prepared.toString().contains(HIDDEN), "the prepared script"),
				() -> assertFalse(result.toString().contains(HIDDEN), "the result"));
	}

	private static String aLoopWith(String script) {
		return "{ \"type\": \"loop\", \"items\": " + script + " }";
	}

	private static LoopScriptAction actionWith(FakeRunScriptEngine engine) {
		return new LoopScriptAction(CalculationFixture.calculation(),
				new ScriptRunner(engine, new ScriptLimits(45, 256), UTC, new RunStop()));
	}

	private static LoopScriptResult execute(ScriptOutcome outcome) {
		return execute(FakeRunScriptEngine.thatRuns(outcome), "{}", new FakeRunValues());
	}

	private static LoopScriptResult execute(FakeRunScriptEngine engine, String inputs, RunValues values) {
		LoopScriptAction action = actionWith(engine);
		return action.execute(action.prepare(node(ALIAS, aLoopWith(scriptOf(CODE, inputs)))), OUTER_ROUND, values);
	}

	private static void assertItems(String expectedJson, LoopScriptResult result) {
		assertEquals(expectedJson, jsonOf(assertInstanceOf(LoopScriptResult.Items.class, result).list()));
	}

	private static NodeError error(NodeErrorCode code, Integer line, String name) {
		return new NodeError(ALIAS, OUTER_ROUND, SCRIPT, code, null, null, line, name, "", null);
	}

	private static NodeError withoutMessage(LoopScriptResult result) {
		NodeError error = errorsOf(result).getFirst();
		return new NodeError(error.alias(), error.round(), error.path(), error.code(), error.reason(), error.position(),
				error.line(), error.error(), "", error.element());
	}

	private static void assertMessageHas(String part, LoopScriptResult result) {
		String message = errorsOf(result).getFirst().message();
		assertTrue(message.contains(part), "\"" + part + "\" is not in the message: " + message);
	}

}
