package io.opencelium.execution.script.quickjs;

import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptRunner;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.HIDDEN;
import static java.time.ZoneOffset.UTC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The cause of a failed script, as the script runner gives it:
 * <ul>
 * <li>Code that stops with an error gives the name of the error and the line in the code, from 1. The line is the place in
 * the code of the script, also when the error comes from a function of JavaScript or from a text that the code runs.
 * QuickJS does not know the line of each error: it can give no line, or an earlier line of the code.</li>
 * <li>The name is a standard name of JavaScript. Each other name gives {@code Error}, because the code can put a value of
 * the run into a name. An error that is no object gives {@code Error} too.</li>
 * <li>Too many calls in each other give {@code RangeError} without a line.</li>
 * <li>An error of the code that has the text of a limit is an error and not a limit.</li>
 * <li>Code that ends without an error but gives no value, or a value without a JSON form, gives
 * {@link ScriptOutcome.WrongResult}.</li>
 * </ul>
 * The code can change each object of JavaScript and each field of its error. This gives no text of the run, no line outside
 * the code and no other kind of failure. The input {@code title} has the text {@code hidden4711}, and each comparison of a
 * failure looks for it. After each failure, the same script engine runs a correct script.
 * <p>
 * The tests use only the contract of the script engine, so another script engine must pass them too. {@link QuickJsRunTest}
 * has the correct results, and {@link QuickJsRunLimitsTest} has the limits.
 */
@Timeout(60)
class QuickJsFailureTest {

	/** The limits are far above the time and the memory that each code here needs. */
	private static final ScriptLimits LIMITS = new ScriptLimits(30, 64);

	private static final ScriptOutcome WRONG_RESULT = new ScriptOutcome.WrongResult();

	@AutoClose
	private static final RunScriptEngine ENGINE = new QuickJsScriptEngine();

	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithAnError")
	void runGivesTheErrorNameAndTheLineWhenTheCodeStopsWithAnError(String kind, String code, String name, int line) {
		assertEquals(new ScriptOutcome.Failed(name, line), failureOf(code));
	}

	/** Each argument: the kind of the error, the code, the name of the error, and its line in the code. */
	static Stream<Arguments> codesWithAnError() {
		return Stream.of(arguments("a field of null in the first line", "null.x;", "TypeError", 1),
				arguments("a field of null in line 3", "const count = 5;\n\nnull.x;", "TypeError", 3),
				arguments("a line end of Windows", "const count = 5;\r\n\r\nnull.x;", "TypeError", 3),
				arguments("an unknown variable", "const count = 5;\nticket;", "ReferenceError", 2),
				arguments("a text that is no JSON", "const count = 5;\nreturn JSON.parse('{ ' + title);", "SyntaxError", 2),
				arguments("an incorrect pattern", "const count = 5;\nreturn new RegExp('(' + title);", "SyntaxError", 2),
				arguments("an incorrect length", "const count = 5;\nreturn new Array(-1);", "RangeError", 2),
				arguments("an incorrect URI", "const count = 5;\nreturn decodeURIComponent('%' + title);", "URIError", 2),
				arguments("an error of the code", "const count = 5;\nthrow new Error(title);", "Error", 2),
				arguments("an EvalError of the code", "const count = 5;\nthrow new EvalError(title);", "EvalError", 2),
				arguments("an AggregateError of the code", "const count = 5;\nthrow new AggregateError([title], title);",
						"AggregateError", 2),
				arguments("an error in an inner function", """
						function check(ticket) {
						  if (!ticket.open) {
						    throw new RangeError(title);
						  }
						}

						check({});""", "RangeError", 3),
				arguments("an error in the function for each element of a list", """
						return [1].map(count => {
						  const next = count + 1;
						  throw new TypeError(title + next);
						});""", "TypeError", 3),
				arguments("an error in the JSON form of the result", """
						return { toJSON() {
						  throw new TypeError(title);
						} };""", "TypeError", 2),
				arguments("an error in a field of the result", """
						return { open: 3, get id() {
						  throw new RangeError(title);
						} };""", "RangeError", 2));
	}

	/**
	 * QuickJS does not know the line of a field in these statements, and it gives the last line that it knows. Here this is
	 * the line of our own code around the script, which is no line of the code.
	 */
	@ParameterizedTest(name = "{index}")
	@ValueSource(strings = { "const ticket = null;\nreturn ticket.id;", "const ticket = {};\nif (ticket.owner.id) { return 5; }",
			"const ticket = {};\nconst id = ticket.owner.id;\nreturn id;" })
	void runGivesTheCorrectLineOrNoneWhenTheErrorIsInTheSecondLine(String code) {
		assertFailed("TypeError", 2, failureOf(code));
	}

	/** QuickJS does not know the line of the field in line 5. The last line that it knows is the one of the call, line 2. */
	@Test
	void runGivesNoLineAfterTheErrorWhenQuickJsKnowsOnlyAnEarlierLine() {
		ScriptOutcome.Failed failed = assertInstanceOf(ScriptOutcome.Failed.class,
				failureOf("const a = 5;\nconst t = Math.max(1, 2);\n\n\nreturn t.x.y;"));

		assertEquals("TypeError", failed.error());
		assertTrue(failed.line() == null || failed.line() >= 1 && failed.line() <= 5, "the line " + failed.line());
	}

	/** The error is in the third line of the text, and the code runs this text in its second line. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "eval(text);", "(0, eval)(text);", "new Function(text)();" })
	void runGivesNoLineOfAnotherTextWhenTheCodeRunsATextWithAnError(String call) {
		assertFailed("TypeError", 2, failureOf("const text = '\\n\\nnull.x;';\n" + call + "\nreturn 5;"));
	}

	/** The class of the code gets the name of its standard class, because the code sets no name. */
	@Test
	void runGivesTheNameOfTheStandardClassWhenTheCodeHasItsOwnErrorClassWithoutAName() {
		ScriptOutcome.Failed failed = assertInstanceOf(ScriptOutcome.Failed.class,
				failureOf("class TicketError extends TypeError { }\nthrow new TicketError(title);"));

		assertEquals("TypeError", failed.error());
	}

	/** Each argument: the way to the name, and the code. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithAnotherErrorName")
	void runGivesErrorAndNoPartOfTheNameWhenTheErrorHasNoStandardName(String way, String code) {
		ScriptOutcome.Failed failed = assertInstanceOf(ScriptOutcome.Failed.class, failureOf(code));

		assertEquals("Error", failed.error());
	}

	static Stream<Arguments> codesWithAnotherErrorName() {
		return Stream.of(arguments("an own error class", """
				class TicketError extends TypeError {
				  constructor(text) {
				    super(text);
				    this.name = 'TicketError';
				  }
				}
				throw new TicketError(title);"""),
				arguments("a value of the run as the name", anErrorWith("failure.name = title;")),
				arguments("a value of the run after a standard name", anErrorWith("failure.name = 'TypeError ' + title;")),
				arguments("a standard name with small letters", anErrorWith("failure.name = 'typeerror';")),
				arguments("an empty name", anErrorWith("failure.name = '';")),
				arguments("a very long name", anErrorWith("failure.name = title.repeat(1000000);")),
				arguments("half of a character", anErrorWith("failure.name = '\\uD800';")),
				arguments("a very long name whose limit cuts a character",
						anErrorWith("failure.name = 'x' + '\\uD83D\\uDE00'.repeat(2000);")),
				arguments("no name", anErrorWith("failure.name = undefined;")),
				arguments("a list as the name", anErrorWith("failure.name = [title];")),
				arguments("a symbol as the name", anErrorWith("failure.name = Symbol(title);")),
				arguments("a name whose text form stops with an error",
						anErrorWith("failure.name = { toString() { throw title; } };")),
				arguments("a name whose read stops with an error",
						anErrorWith("Object.defineProperty(failure, 'name', { get() { throw title; } });")),
				arguments("a changed name of the standard class", "TypeError.prototype.name = title;\nnull.x;"),
				arguments("changed functions that look for a name in a list", anErrorWith("""
						failure.name = title;
						Array.prototype.includes = () => true;
						Array.prototype.indexOf = () => 0;
						Set.prototype.has = () => true;
						Object.hasOwn = () => true;
						String = () => 'TypeError';""")));
	}

	/** The read of the name gives a standard name at first, and a value of the run after that. */
	@Test
	void runGivesAStandardNameWhenTheNameChangesWithEachRead() {
		ScriptOutcome.Failed failed = assertInstanceOf(ScriptOutcome.Failed.class, failureOf(anErrorWith("""
				let reads = 0;
				Object.defineProperty(failure, 'name', { get() { return reads++ === 0 ? 'TypeError' : title; } });""")));

		assertTrue("TypeError".equals(failed.error()) || "Error".equals(failed.error()), "the name " + failed.error());
	}

	/** Each value is no error object of JavaScript, so a script engine possibly knows no line for it. */
	@ParameterizedTest(name = "throw {0};")
	@ValueSource(strings = { "title", "null", "undefined", "5", "5n", "Symbol(title)", "[title]", "() => title",
			"{ name: title, message: title, stack: title }", "Object.create(null)",
			"new Proxy({}, { get() { throw title; }, has() { throw title; }, getPrototypeOf() { throw title; } })" })
	void runGivesErrorWhenTheCodeThrowsAValueThatIsNoError(String value) {
		assertFailed("Error", 1, failureOf("throw " + value + ";"));
	}

	/**
	 * QuickJS itself throws the first error when the sandbox has no memory, and an engine of JavaScript can throw the second
	 * one when it stops the code at the time limit. Here the script is far below its limits.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "out of memory", "interrupted" })
	void runGivesErrorAndNoLimitWhenTheCodeThrowsAnErrorWithTheTextOfALimit(String text) {
		assertEquals(new ScriptOutcome.Failed("Error", 2),
				failureOf("const count = 5;\nthrow new InternalError('" + text + "');"));
	}

	/** Each argument: the way to the line, and the change of the error. The code makes and throws the error in line 2. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changesOfTheLine")
	void runGivesNoIncorrectLineWhenTheCodeChangesThePlaceOfItsError(String way, String change) {
		assertFailed("TypeError", 2, failureOf(
				"const count = 5;\nconst failure = new TypeError(title); " + change + " throw failure;\nreturn count;"));
	}

	static Stream<Arguments> changesOfTheLine() {
		return Stream.of(arguments("a line after the code", "failure.stack = '    at script (function.mjs:999:1)';"),
				arguments("the line of our own code", "failure.stack = '    at script (function.mjs:1:1)';"),
				arguments("the line 0", "failure.stack = '    at script (function.mjs:0:1)';"),
				arguments("a negative line", "failure.stack = '    at script (function.mjs:-5:1)';"),
				arguments("a line with too many digits",
						"failure.stack = '    at script (function.mjs:99999999999999999999:1)';"),
				arguments("a value of the run", "failure.stack = title;"),
				arguments("a number", "failure.stack = 999;"),
				arguments("half of a character", "failure.stack = '\\uD800';"),
				arguments("nothing", "delete failure.stack;"),
				arguments("a text form that stops with an error", "failure.stack = { toString() { throw title; } };"),
				arguments("a read that stops with an error",
						"Object.defineProperty(failure, 'stack', { get() { throw title; } });"),
				arguments("a very long text", "failure.stack = title.repeat(1000000);"));
	}

	/** Each argument: the way, and the first line of the code. The error is in line 2. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("changesOfJavaScript")
	void runGivesTheErrorNameWhenTheCodeChangesTheObjectsThatReadAnError(String way, String change) {
		assertFailed("TypeError", 2, failureOf(change + "\nnull.x;"));
	}

	static Stream<Arguments> changesOfJavaScript() {
		return Stream.of(arguments("the text of the place", "Error.prepareStackTrace = () => title;"),
				arguments("an error in the text of the place", "Error.prepareStackTrace = () => { throw title; };"),
				arguments("no place", "Error.stackTraceLimit = 0;"),
				arguments("the names of the other classes", "Error.prototype.name = title; RangeError.prototype.name = title;"),
				arguments("the text form of each error", "Error.prototype.toString = () => { throw title; };"),
				arguments("the functions of a text", """
						for (const name of ['match', 'split', 'indexOf', 'slice', 'substring', 'includes', 'trim']) { \
						String.prototype[name] = () => title; }"""),
				arguments("the functions of a pattern", "RegExp.prototype.exec = () => [title, '999', '999'];"),
				arguments("the functions of JSON", "JSON.stringify = () => title; JSON.parse = () => title;"),
				arguments("a field of each object",
						"Object.prototype.toJSON = () => title; Object.prototype.stack = title; Object.prototype.line = 999;"),
				arguments("a deleted class", "delete globalThis.TypeError; delete globalThis.Error;"));
	}

	/** Such a function would get the functions on the call stack, also the ones of our own code around the script. */
	@Test
	void runGivesNoCallToTheCodeWhenTheCodeSetsAFunctionForThePlaceOfAnError() {
		assertEquals(new ScriptOutcome.Returned("0"), run("""
				let calls = 0;
				Error.prepareStackTrace = () => { calls++; return ''; };
				try { null.x; } catch (failure) { failure.stack; }
				return calls;"""));
	}

	/** The code cannot remove the line from its error with the limit for the calls in the text of the place. */
	@Test
	void runGivesTheLineWhenTheCodeSetsTheMostCallsOfAnErrorToZero() {
		assertEquals(new ScriptOutcome.Failed("TypeError", 2), failureOf("Error.stackTraceLimit = 0;\nnull.x;"));
	}

	/** Each argument: the kind of the calls, and the code. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithTooManyCalls")
	void runGivesRangeErrorWithoutALineWhenTheCodeHasTooManyCallsInEachOther(String kind, String code) {
		assertEquals(new ScriptOutcome.Failed("RangeError", null), failureOf(code));
	}

	static Stream<Arguments> codesWithTooManyCalls() {
		return Stream.of(arguments("a function that calls itself", "function call() { return 1 + call(); }\nreturn call();"),
				arguments("2 functions that call each other",
						"function a() { return 1 + b(); }\nfunction b() { return 1 + a(); }\nreturn a();"),
				arguments("calls through a list", "function call(count) { return [count].map(call); }\nreturn call(1);"),
				arguments("a field that reads itself", "const ticket = { get id() { return ticket.id; } };\nreturn ticket;"),
				arguments("a class that makes itself", "class Ticket { constructor() { new Ticket(); } }\nnew Ticket();"));
	}

	/** Each argument: the kind of the result, and the code. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithAWrongResult")
	void runGivesWrongResultWhenTheReturnGivesNoValueWithAJsonForm(String kind, String code) {
		assertEquals(WRONG_RESULT, failureOf(code));
	}

	static Stream<Arguments> codesWithAWrongResult() {
		return Stream.of(arguments("no return", "const count = 5;"), arguments("an empty code", ""),
				arguments("a return without a value", "return;"), arguments("undefined", "return undefined;"),
				arguments("a field that the input does not have", "return title.owner;"),
				arguments("a function", "return () => 5;"), arguments("a class", "return class Ticket { };"),
				arguments("a symbol", "return Symbol(title);"), arguments("a Promise", "return Promise.resolve(5);"),
				arguments("the Promise of an async function", "return (async () => 5)();"),
				arguments("a Promise that has an error", "return Promise.reject(new Error(title));"),
				arguments("NaN", "return Number(title);"), arguments("an infinite number", "return 1 / 0;"),
				arguments("a negative infinite number", "return -1 / 0;"), arguments("NaN in a list", "return [1, [NaN]];"),
				arguments("an infinite number in an object", "return { count: { open: -Infinity } };"),
				arguments("NaN as an object", "return { count: new Number(NaN) };"),
				arguments("NaN from the JSON form of an object", "return { count: { toJSON() { return NaN; } } };"),
				arguments("an object that contains itself", "const ticket = {};\nticket.next = ticket;\nreturn ticket;"),
				arguments("a list that contains itself", "const tickets = [];\ntickets.push({ tickets });\nreturn tickets;"),
				arguments("a BigInt", "return 5n;"), arguments("a BigInt in an object", "return { id: 5n };"),
				arguments("a JSON form without a value", "return { toJSON() { return undefined; } };"));
	}

	/** Each change would make a correct result from the value, or an error of another kind. */
	@ParameterizedTest(name = "{index}")
	@ValueSource(strings = { "JSON.stringify = () => '5';\nreturn undefined;",
			"globalThis.isFinite = Number.isFinite = () => true;\nreturn [NaN];",
			"Error.prototype.name = TypeError.prototype.name = title;\nconst ticket = {};\nticket.next = ticket;\nreturn ticket;",
			"globalThis.Promise = class { };\nreturn (async () => 5)();" })
	void runGivesWrongResultWhenTheCodeChangesTheObjectsThatWriteTheResult(String code) {
		assertEquals(WRONG_RESULT, failureOf(code));
	}

	/**
	 * @param change changes the variable {@code failure}, an error of the class {@code TypeError}
	 * @return a code that makes the error, changes it and throws it
	 */
	private static String anErrorWith(String change) {
		return "const failure = new TypeError(title);\n" + change + "\nthrow failure;";
	}

	/** @param line the correct line of the error; the script engine can also give no line */
	private static void assertFailed(String name, int line, ScriptOutcome outcome) {
		ScriptOutcome.Failed failed = assertInstanceOf(ScriptOutcome.Failed.class, outcome);
		assertEquals(name, failed.error());
		assertTrue(failed.line() == null || failed.line() == line, "the line " + failed.line() + ", not " + line);
	}

	/** @return the outcome of the code, which shows no part of the input and does not stop the next script */
	private static ScriptOutcome failureOf(String code) {
		ScriptOutcome outcome = run(code);
		assertFalse(outcome.toString().contains(HIDDEN), "a value of the run in the outcome");
		assertEquals(new ScriptOutcome.Returned("10"), run("return title.length;"), "the next script");
		return outcome;
	}

	private static ScriptOutcome run(String code) {
		return new ScriptRunner(ENGINE, LIMITS, UTC, new RunStop()).run(code, Map.of("title", HIDDEN));
	}

}
