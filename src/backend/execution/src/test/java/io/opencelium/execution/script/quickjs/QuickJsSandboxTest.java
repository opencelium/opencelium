package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

import static io.opencelium.execution.testsupport.fixture.JsonFixture.inputsOf;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.valueOf;
import static java.time.ZoneOffset.UTC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The code of a script finds only the standard objects of JavaScript, its inputs and {@code console}:
 * <ul>
 * <li>It finds no name that leads to the process, to a file, to the network, to an environment variable, to a timer or to a
 * Java class. This is also true for code that the script makes from a text while it runs.</li>
 * <li>Each call starts clean: it finds no variable of an earlier call, and no object that an earlier call changed.</li>
 * <li>It can print with 5 functions of {@code console}. The printed text has no effect on the result, also when it is very
 * long.</li>
 * </ul>
 * The tests use only the contract of the script engine, so another script engine must pass them too.
 */
@Timeout(60)
class QuickJsSandboxTest {

	/** The limits are far above the time and the memory that each code here needs. */
	private static final ScriptLimits LIMITS = new ScriptLimits(30, 64);

	/**
	 * The names of the JavaScript standard without {@code Intl}, {@code console}, and 4 names without an access to the
	 * process: an error of QuickJS, the 2 converters between a text and its bytes, and a function that puts work after the
	 * script. A script engine does not need to have all of them.
	 */
	private static final Set<String> PERMITTED = Set.of("globalThis", "Infinity", "NaN", "undefined", "eval", "isFinite",
			"isNaN", "parseFloat", "parseInt", "decodeURI", "decodeURIComponent", "encodeURI", "encodeURIComponent", "escape",
			"unescape", "AggregateError", "Array", "ArrayBuffer", "AsyncDisposableStack", "BigInt", "BigInt64Array",
			"BigUint64Array", "Boolean", "DataView", "Date", "DisposableStack", "Error", "EvalError",
			"FinalizationRegistry", "Float16Array", "Float32Array", "Float64Array", "Function", "Int8Array", "Int16Array",
			"Int32Array", "Iterator", "Map", "Number", "Object", "Promise", "Proxy", "RangeError", "ReferenceError",
			"RegExp", "Set", "SharedArrayBuffer", "String", "SuppressedError", "Symbol", "SyntaxError", "TypeError",
			"Uint8Array", "Uint8ClampedArray", "Uint16Array", "Uint32Array", "URIError", "WeakMap", "WeakRef", "WeakSet",
			"Atomics", "JSON", "Math", "Reflect", "console", "InternalError", "TextDecoder", "TextEncoder",
			"queueMicrotask");

	/** The names with an access to the process or to the outside in QuickJS, in its libraries, in Node.js and in a browser. */
	private static final String FORBIDDEN = """
			['java_invoke', 'Javy', 'plugin', 'quickjs4j_engine', 'std', 'os', 'bjson', 'print', 'scriptArgs', 'load',
			 'loadScript', 'require', 'module', 'process', 'Buffer', 'Deno', 'Bun', 'fetch', 'XMLHttpRequest', 'WebSocket',
			 'Worker', 'navigator', 'performance', 'setTimeout', 'setInterval', 'setImmediate', 'Java', 'Packages', 'java',
			 'Polyglot', 'WebAssembly', 'Intl']""";

	@AutoClose
	private static final RunScriptEngine ENGINE = new QuickJsScriptEngine();

	/** A symbol is a name too, and the standard has only 1 on the global object. */
	@Test
	void runShowsOnlyThePermittedNamesWhenTheCodeListsTheGlobalObject() {
		Set<String> others = new TreeSet<>();
		for (Object name : (List<?>) resultOf("""
				const names = [];
				for (let object = globalThis; object !== Object.prototype && object !== null;
				     object = Object.getPrototypeOf(object)) {
				  names.push(...Reflect.ownKeys(object).map(String));
				}
				return names;""")) {
			others.add((String) name);
		}
		others.removeAll(PERMITTED);
		others.remove("Symbol(Symbol.toStringTag)");

		assertEquals(Set.of(), others);
	}

	/** Each argument: the way to the name, and an expression that gives the type of the name in the variable {@code name}. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("waysToAName")
	void runFindsNoNameOfTheProcessWhenTheCodeLooksForIt(String way, String typeOfTheName) {
		assertEquals(List.of(), resultOf("return " + FORBIDDEN + ".filter(name => " + typeOfTheName + " !== 'undefined');"));
	}

	static Stream<Arguments> waysToAName() {
		return Stream.of(arguments("the global object", "typeof globalThis[name]"),
				arguments("eval in the script", "eval('typeof ' + name)"),
				arguments("eval outside the script", "(0, eval)('typeof ' + name)"),
				arguments("a new function", "new Function('return typeof ' + name)()"),
				arguments("the constructor of a function", "(() => 5).constructor('return typeof ' + name)()"),
				arguments("this of a function outside the strict mode",
						"typeof new Function('return this')()[name]"));
	}

	@Test
	void runFindsOnly5FunctionsWhenTheCodeListsTheConsole() {
		assertEquals(List.of("debug", "error", "info", "log", "warn"),
				resultOf("return Object.keys(console).filter(name => typeof console[name] === 'function').sort();"));
	}

	/** The first script leaves its input in a global variable, and it changes the objects that each script uses. */
	@Test
	void runFindsNothingOfTheFirstCallWhenAnotherScriptRunsAfterIt() {
		PreparedScript first = prepared("""
				globalThis.kept = title;
				Object.prototype.kept = title;
				Array.prototype.map = () => title;
				JSON.stringify = () => '"changed"';
				console.kept = title;
				return 5;""", "title");
		PreparedScript second = prepared("""
				return [ typeof kept, typeof title, typeof {}.kept, typeof console.kept, [1, 2].map(n => n + 1) ];""");
		ENGINE.run(first, UTC, inputsOf("{ \"title\": \"Printer\" }"), () -> false);

		assertEquals(valueOf("[ \"undefined\", \"undefined\", \"undefined\", \"undefined\", [2, 3] ]"),
				resultOf(ENGINE.run(second, UTC, inputsOf("{}"), () -> false)));
	}

	@Test
	void runFindsNothingOfTheFirstCallWhenTheSamePreparedScriptRunsAgain() {
		PreparedScript script = prepared("globalThis.calls = (globalThis.calls ?? 0) + 1;\nreturn globalThis.calls;");

		assertEquals(1, resultOf(ENGINE.run(script, UTC, inputsOf("{}"), () -> false)));
		assertEquals(1, resultOf(ENGINE.run(script, UTC, inputsOf("{}"), () -> false)));
	}

	/** The object with an error in its text form shows that the text has no effect on the run. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "log", "info", "warn", "error", "debug" })
	void runGivesTheResultWhenTheCodePrintsEachKindOfValue(String function) {
		assertEquals(5, resultOf("""
				console.FUNCTION();
				console.FUNCTION('Printer', 5, null, undefined, { id: 1 }, [1], Symbol('open'), 5n, new Error('closed'));
				console.FUNCTION({ toString() { throw new Error('closed'); }, toJSON() { throw new Error('closed'); } });
				return 5;""".replace("FUNCTION", function)));
	}

	/** The code prints 500 MB, and the sandbox has 64 MB. */
	@Test
	void runGivesTheResultWhenTheCodePrintsAVeryLongText() {
		assertEquals(5, resultOf("""
				const text = 'x'.repeat(1000000);
				for (let i = 0; i < 100; i++) {
				  console.log(text);
				  console.info(text);
				  console.warn(text);
				  console.error(text);
				  console.debug(text);
				}
				return 5;"""));
	}

	/** @return the result of a code without inputs, as a value of Java */
	private static Object resultOf(String code) {
		return resultOf(ENGINE.run(prepared(code), UTC, inputsOf("{}"), () -> false));
	}

	private static Object resultOf(ScriptOutcome outcome) {
		return valueOf(assertInstanceOf(ScriptOutcome.Returned.class, outcome).json());
	}

	private static PreparedScript prepared(String code, String... inputs) {
		ScriptPreparation preparation = ENGINE.prepare(code, Stream.of(inputs).map(InputName::new).toList(), LIMITS,
				new WaitBudget(Duration.ofSeconds(30)));
		return assertInstanceOf(ScriptPreparation.Prepared.class, preparation).script();
	}

}
