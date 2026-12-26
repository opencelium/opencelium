package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.inputsOf;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The script engine runs a prepared script with its inputs:
 * <ul>
 * <li>Each input is a variable with its JSON type. The text of an input is never read as JavaScript.</li>
 * <li>The result is the JSON value that {@code JSON.stringify} makes from the value of {@code return}. {@code return null;}
 * gives {@code null}.</li>
 * <li>A script fails when it stops with an error, when it gives no value or a value without a JSON form, and when it is
 * above a limit. The next script then runs correctly.</li>
 * <li>A script ends at its {@code return}, so no work of a Promise changes the result or holds the thread.</li>
 * </ul>
 * The tests use only the contract of the script engine, so another script engine must pass them too.
 * {@link QuickJsSandboxTest} has what the code can see.
 */
@Timeout(60)
class QuickJsRunTest {

	/** The limits are far above the time and the memory that each code here needs, except the codes above a limit. */
	private static final ScriptLimits LIMITS = new ScriptLimits(30, 64);

	private static final ScriptOutcome FAILED = new ScriptOutcome.Failed();

	@AutoClose
	private static final RunScriptEngine ENGINE = new QuickJsScriptEngine();

	/** Each argument: the code, and the result as JSON. A date gives the text of the time in UTC. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithAResult")
	void runGivesTheJsonValueOfTheReturnWhenTheCodeReturnsAValue(String code, String json) {
		assertResult(json, run(code, "{}"));
	}

	static Stream<Arguments> codesWithAResult() {
		return Stream.of(arguments("return { open: 3, team: 'blue', ids: [1, 2] };",
				"{ \"open\": 3, \"team\": \"blue\", \"ids\": [1, 2] }"),
				arguments("return [];", "[]"),
				arguments("return 'Grüße € \"\\\\\" \\u{1F600} \\n';", "\"Grüße € \\\"\\\\\\\" \\uD83D\\uDE00 \\n\""),
				arguments("return '';", "\"\""),
				arguments("return 0.25;", "0.25"),
				arguments("return true;", "true"),
				arguments("return null;", "null"),
				arguments("return { open: 3, closed: undefined, count() { return 5; } };", "{ \"open\": 3 }"),
				arguments("return [undefined];", "[null]"),
				arguments("return new Date(0);", "\"1970-01-01T00:00:00.000Z\""),
				arguments("return '{#getTickets_1.rs.body} {token} :id';", "\"{#getTickets_1.rs.body} {token} :id\""),
				arguments("function twice(n) { return 2 * n; }\nreturn [1, 2].map(twice);", "[2, 4]"));
	}

	@Test
	void runGivesTheCodeEachInputAsAVariableWithItsJsonTypeWhenTheScriptHasInputs() {
		String inputs = """
				{ "count": 3, "title": "Printer", "open": false, "tickets": [ { "id": 1 }, { "id": 2 } ],
				  "team": { "name": "blue" }, "nothing": null }""";

		assertResult("""
				{ "count": 4, "title": 7, "open": true, "tickets": [ 1, 2 ], "team": "blue", "nothing": true }""", run("""
				return { count: count + 1, title: title.length, open: !open, tickets: tickets.map(ticket => ticket.id),
				         team: team.name, nothing: nothing === null };""", inputs));
	}

	/** The 2 numbers are the largest and the smallest whole number that JavaScript holds exactly. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(quoteCharacter = '\'', value = { "\"9007199254740993\"", "\"-9007199254740993\"", "9007199254740991",
			"-9007199254740991" })
	void runGivesTheSameIdWhenTheCodeReturnsALargeOne(String id) {
		assertResult(id, run("return id;", "{ \"id\": " + id + " }"));
	}

	/** Each text would end a text or a comment of JavaScript, or it would be code. */
	@ParameterizedTest(name = "{index}")
	@MethodSource("textsWithTheCharactersOfACode")
	void runReadsAnInputOnlyAsAValueWhenItsTextHasTheFormOfCode(String text) {
		String input = "{ \"title\": " + jsonOf(text) + " }";

		assertResult(jsonOf(text), run("return title;", input));
	}

	static List<String> textsWithTheCharactersOfACode() {
		return List.of("'; return 5; //", "\"); globalThis.changed = 1; (\"", "`${1 + 1}`", "*/ return 5; /*", "\\",
				"\\u0027", "line 1\r\nline 2", "\u2028\u2029", "\u0000", "</script>", "{ \"$oc_expr\": \"1\" }");
	}

	/** The code reads its input at such a name, but the script engine still reads the inputs and writes the result. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "JSON", "Object", "Promise", "console", "globalThis", "undefined", "inputs", "script",
			"result" })
	void runGivesTheInputWhenItHasTheNameOfAnObjectOfJavaScript(String name) {
		assertResult("{ \"value\": 5 }", run("return { value: " + name + " };", "{ \"" + name + "\": 5 }"));
	}

	/** An own field with the name of the prototype is only a field, as in {@code JSON.parse}. */
	@Test
	void runGivesEachFieldOfAnInputWhenItHasTheNameOfThePrototype() {
		String inputs = "{ \"team\": { \"__proto__\": { \"admin\": true }, \"name\": \"blue\" } }";

		assertResult("[ \"undefined\", [ \"__proto__\", \"name\" ] ]",
				run("return [typeof team.admin, Object.keys(team)];", inputs));
	}

	/** Each argument: the reason, and the code. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesThatFail")
	void runGivesFailedWhenTheCodeGivesNoValue(String reason, String code) {
		assertEquals(FAILED, run(code, "{ \"title\": \"Printer\" }"));
		assertResult("\"Printer\"", run("return title;", "{ \"title\": \"Printer\" }"));
	}

	static Stream<Arguments> codesThatFail() {
		return Stream.of(arguments("an error of the code", "throw new Error(title);"),
				arguments("a text as the error", "throw title;"),
				arguments("null as the error", "throw null;"),
				arguments("an error of JavaScript", "const ticket = null;\nreturn ticket.id;"),
				arguments("an unknown variable", "return ticket;"),
				arguments("an error in the JSON form", "return { toJSON() { throw new Error(title); } };"),
				arguments("too many calls in each other", "function call() { return 1 + call(); }\nreturn call();"),
				arguments("no return", "const count = 5;"),
				arguments("no value", "return;"),
				arguments("undefined", "return undefined;"),
				arguments("a function", "return () => 5;"),
				arguments("a symbol", "return Symbol('open');"),
				arguments("a Promise", "return Promise.resolve(5);"),
				arguments("the Promise of an async function", "return (async () => 5)();"),
				arguments("NaN", "return Number(title);"),
				arguments("an infinite number", "return 1 / 0;"),
				arguments("NaN in a list", "return [1, [NaN]];"),
				arguments("an infinite number in an object", "return { count: { open: -Infinity } };"),
				arguments("an object that contains itself", "const ticket = {};\nticket.next = ticket;\nreturn ticket;"),
				arguments("a BigInt, which has no JSON form", "return 5n;"));
	}

	/** Each argument: the reason, and the code. The script has 2 seconds and 32 MB. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithoutAnEnd")
	void runGivesFailedAndRunsTheNextScriptWhenACodeIsAboveALimit(String reason, String code) {
		ScriptLimits small = new ScriptLimits(2, 32);

		assertEquals(FAILED, ENGINE.run(prepared(code, small), inputsOf("{}")));
		assertResult("5", ENGINE.run(prepared("return 5;", small), inputsOf("{}")));
	}

	static Stream<Arguments> codesWithoutAnEnd() {
		return Stream.of(arguments("the time", "while (true) { }"),
				arguments("the memory", "const texts = [];\nwhile (true) { texts.push('x'.repeat(1000) + texts.length); }"));
	}

	/** Each argument: the code, and the result as JSON. The end of the script is long before its time limit of 30 seconds. */
	@ParameterizedTest(name = "{index}")
	@MethodSource("codesWithWorkAfterTheReturn")
	void runEndsAtTheReturnWhenAPromiseStillHasWork(String code, String json) {
		assertResult(json, assertTimeout(Duration.ofSeconds(10), () -> run(code, "{}")));
	}

	static Stream<Arguments> codesWithWorkAfterTheReturn() {
		return Stream.of(arguments("Promise.resolve().then(() => { while (true) { } });\nreturn 5;", "5"),
				arguments("const count = { open: 1 };\nPromise.resolve().then(() => { count.open = 2; });\nreturn count;",
						"{ \"open\": 1 }"),
				arguments("Promise.reject(new Error('closed'));\nreturn 5;", "5"));
	}

	@Test
	void runGivesTheResultOfEachCallWhenAPreparedScriptRunsWithOtherInputs() {
		PreparedScript script = prepared("return count + 1;", LIMITS, "count");

		assertResult("2", ENGINE.run(script, inputsOf("{ \"count\": 1 }")));
		assertResult("8", ENGINE.run(script, inputsOf("{ \"count\": 7 }")));
	}

	/** The run keeps 5 MB of prepared scripts or less, so it must know the size of each one. */
	@Test
	void prepareGivesASizeAboveTheOneOfTheCodeWhenTheCodeHasALongText() {
		PreparedScript script = prepared("return '" + "x".repeat(100_000) + "';", LIMITS);

		assertNotNull(script, "the prepared script");
		long size = script.sizeInBytes();
		assertTrue(size >= 100_000 && size < 1_000_000, "the size " + size);
	}

	/** A log line shows a value of Java in its text form, and the code can hold data of an OpenCelium user. */
	@Test
	void toStringShowsNoPartOfTheCodeWhenTheScriptIsPrepared() {
		PreparedScript script = prepared("return '" + HIDDEN + "';", LIMITS);

		assertNotNull(script, "the prepared script");
		assertAll(() -> assertFalse(script.toString().contains(HIDDEN), "a text of the code"),
				() -> assertFalse(script.toString().contains("return"), "a word of the code"));
	}

	/** Compares the result as a JSON value, because a character of a text has more than 1 form in JSON. */
	private static void assertResult(String json, ScriptOutcome outcome) {
		assertEquals(valueOf(json), valueOf(assertInstanceOf(ScriptOutcome.Returned.class, outcome).json()));
	}

	/** @param inputs the JSON object with the value of each input */
	private static ScriptOutcome run(String code, String inputs) {
		String[] names = ((Map<?, ?>) valueOf(inputs)).keySet().toArray(String[]::new);
		return ENGINE.run(prepared(code, LIMITS, names), inputsOf(inputs));
	}

	private static PreparedScript prepared(String code, ScriptLimits limits, String... inputs) {
		ScriptPreparation preparation = ENGINE.prepare(code, Stream.of(inputs).map(InputName::new).toList(), limits,
				new WaitBudget(Duration.ofSeconds(30)));
		return assertInstanceOf(ScriptPreparation.Prepared.class, preparation).script();
	}

}
