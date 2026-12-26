package io.opencelium.execution.script.quickjs;

import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.WaitBudget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check of a code with QuickJS. The code is the body of 1 function in the strict mode of JavaScript, with the inputs
 * as its parameters.
 * <ul>
 * <li>A syntax error gives its cause as QuickJS gives it, and the number of the line in the code. The line is from 1 to the
 * number of the lines, also when QuickJS finds the error after the last line. An error in a regular expression has no
 * line.</li>
 * <li>Code that closes its function is incorrect, also when the text around it makes correct JavaScript.</li>
 * <li>The check runs nothing: code without an end is correct, and an unknown variable is no error.</li>
 * <li>An input is a variable of the code, so a second declaration of it is a syntax error.</li>
 * </ul>
 * {@link QuickJsPrepareTest} gives the same codes to the preparation of a script for a run. {@link QuickJsLimitsTest} has
 * the limits of a check. The texts of the causes are those of the QuickJS version of this module: a new version can change
 * them.
 */
@Timeout(20)
class QuickJsCheckTest {

	private static final Duration LONG_WAIT = Duration.ofSeconds(10);

	@AutoClose
	private static final QuickJsScriptEngine ENGINE = new QuickJsScriptEngine();

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctCodes")
	void checkGivesCorrectWhenTheCodeIsTheBodyOfAFunction(String statement, String code) {
		assertEquals(new ScriptCheck.Correct(), check(code, "tickets"));
	}

	/** The input {@code tickets} belongs to each code. A brace in a text, in a comment or in a pattern closes nothing. */
	static Stream<Arguments> correctCodes() {
		return Stream.of(
				arguments("the example with 2 lines",
						"const open = tickets.filter(t => t.state === 'open');\nreturn { open: open.length };"),
				arguments("a declaration", "const { x, ...y } = tickets;\nlet z, [a = 1] = y;\nreturn [...a, x, z];"),
				arguments("a loop with a label",
						"a: for (const x of tickets) { for (const y in x) { if (y) continue a; else break a; } }"),
				arguments("a loop with a count", "for (let i = 0; i < 5; i++) { tickets[i]--; }"),
				arguments("a loop with do", "do { tickets.pop(); } while (tickets.length)\nreturn 5"),
				arguments("an if", "if (tickets) return 5; else if (tickets.a) { } else return 6;"),
				arguments("a switch", "switch (tickets) { case 1: return 5; default: break; }"),
				arguments("a try with catch and finally",
						"try { throw new Error('a'); } catch { return 5; } finally { tickets.pop(); }"),
				arguments("a class",
						"class A extends Map { #p = 1; static { this.x = 5; } get y() { return super.size; } }\nreturn A;"),
				arguments("an asynchronous function",
						"const f = async () => { await a(); for await (const x of tickets) { x(); } };\nreturn f;"),
				arguments("a generator", "function* g() { const x = yield 5; yield* tickets; }\nreturn g;"),
				arguments("an object with methods",
						"return { tickets, 'b-c': 5, [d]: 6, get e() { return 7; }, f() { return super.g; } };"),
				arguments("the operators of new versions",
						"tickets ||= 5; tickets.b ??= 7;\nreturn tickets?.a?.[0] ?? 2 ** 3;"),
				arguments("numbers", "return 10n + 1_000n;"),
				arguments("a template in a template", "return `a ${ `b ${ '}' }` } }`;"),
				arguments("a pattern with braces", "return tickets.replace(/[(){}\\[\\]'\"`/]/g, '') / 5 / 6;"),
				arguments("a brace in a comment of a line", "// } a"),
				arguments("a brace in a comment", "/* } */ return 5; // {"),
				arguments("a comment without a line end after it", "return 5; // a"),
				arguments("a directive", "'use strict';\nreturn 5;"),
				arguments("only a semicolon", ";"),
				arguments("a return without a value", "return\n5;"),
				arguments("a debugger statement", "debugger;"),
				arguments("the input as another variable in a function", "return tickets.map(tickets => tickets);"),
				arguments("letters of other languages", "const größe = '\uD83D\uDE00 €'; // ä\nreturn größe;"),
				arguments("the texts of a reference and of a placeholder", "return '{#getUser_1.rs.body.$}' + '{token}';"));
	}

	/** A run would find each of these mistakes, and the first code has no end. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesWithAMistakeOfARun")
	void checkRunsNothingAndGivesCorrectWhenOnlyARunWouldFindTheMistake(String code) {
		assertEquals(new ScriptCheck.Correct(), check(code));
	}

	static Stream<String> codesWithAMistakeOfARun() {
		return Stream.of("while (true) {}", "for (;;) { }", "return unknown;", "x = 5;", "const a = 5;",
				"throw new Error('a');", "return null.a;");
	}

	@Test
	void checkGivesCorrectWhenTheCodeReadsEachOf50Inputs() {
		String[] inputs = IntStream.range(0, 50).mapToObj(i -> "input_" + i + "_" + "a".repeat(90)).toArray(String[]::new);

		assertEquals(new ScriptCheck.Correct(), check("return [" + String.join(", ", inputs) + "];", inputs));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("syntaxErrors")
	void checkGivesTheCauseAndTheLineWhenTheCodeHasASyntaxError(String kind, String code, String cause, int line) {
		assertEquals(new ScriptCheck.Incorrect(cause, line), check(code));
	}

	static Stream<Arguments> syntaxErrors() {
		return Stream.of(
				arguments("a missing value", "const x = 1;\nconst y = ;\nreturn y;",
						"unexpected token in expression: ';'", 2),
				arguments("a missing parenthesis", "\n\nif a { }", "Unexpected identifier 'a'", 3),
				arguments("a missing bracket", "return [1, 2;", "Unexpected token ';'", 1),
				arguments("a missing separator", "let b c;", "expecting ';'", 1),
				arguments("a missing quote", "const a = 5;\nconst b = 'abc;\nreturn b;", "unexpected end of string", 2),
				arguments("an unknown character", "return @;", "unexpected token in expression: '@'", 1),
				arguments("an incorrect escape", "return 'a\\x1';", "Invalid hexadecimal escape sequence", 1),
				arguments("a second declaration", "let a;\nlet a;", "invalid redefinition of lexical identifier", 2),
				arguments("a constant without a value", "const a;", "missing initializer for variable", 1),
				arguments("an assignment to a number", "5 = a;", "invalid assignment left-hand side", 1),
				arguments("a break outside a loop", "break;", "break must be inside loop or switch", 1),
				arguments("a second label", "a:\na: b();", "duplicate label name", 2),
				arguments("a reserved word as a variable", "const interface = 5;", "variable name expected", 1),
				arguments("with, which the strict mode refuses", "with (a) { b; }", "invalid keyword: with", 1),
				arguments("an old number, which the strict mode refuses", "return 010;",
						"Octal literals are not allowed in strict mode", 1),
				arguments("an assignment to eval, which the strict mode refuses", "eval = 5;",
						"invalid lvalue in strict mode", 1),
				arguments("an await outside an asynchronous function", "const a = await b();",
						"unexpected 'await' keyword", 1),
				arguments("a yield outside a generator", "yield 5;", "unexpected 'yield' keyword", 1),
				arguments("a super outside a method", "return super.toString();", "'super' is only valid in a method", 1),
				arguments("an export", "export const a = 5;", "unsupported keyword: export", 1),
				arguments("an error after a text and a comment with more lines",
						"const t = `a\n\nb`;\n/* a\n b */\nconst y = ;", "unexpected token in expression: ';'", 6));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectRegularExpressions")
	void checkGivesTheCauseWithoutALineWhenARegularExpressionIsIncorrect(String code, String cause) {
		assertEquals(new ScriptCheck.Incorrect(cause, null), check(code));
	}

	static Stream<Arguments> incorrectRegularExpressions() {
		return Stream.of(arguments("const a = 1;\nreturn /(/.test('a');", "expecting ')'"),
				arguments("const a = 1;\nreturn /[b-a]/;", "invalid class range"),
				arguments("const a = 1;\nreturn /a/gg;", "invalid regular expression flags"));
	}

	/** QuickJS finds each of these errors in the text after the code, which is no part of the code. */
	@ParameterizedTest(name = "{index}")
	@MethodSource("codesWithoutAnEnd")
	void checkGivesTheLastLineWhenQuickJsFindsTheErrorAfterTheCode(String code, int lastLine) {
		ScriptCheck.Incorrect result = assertIncorrect(check(code));

		assertNotNull(result.cause(), "the cause");
		assertEquals(lastLine, result.line());
	}

	static Stream<Arguments> codesWithoutAnEnd() {
		return Stream.of(arguments("if (1) {\nreturn 5;", 2), arguments("return 5;\n}", 2), arguments("return 5; /* a", 1),
				arguments("const a = 5;\n\nreturn `a", 3), arguments("try { }", 1), arguments("return [\n1,\n2", 3));
	}

	/**
	 * JavaScript has 5 line ends. The error of the first code is in its second line, and the one of the second code is
	 * after its last line.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("lineEnds")
	void checkCountsTheLineWhenTheCodeHasALineEndOfJavaScript(String name, String lineEnd) {
		String inTheMiddle = String.join(lineEnd, "const x = 1;", "const y = ;", "return y;");
		String afterTheEnd = String.join(lineEnd, "return 5; // a", "}");

		assertEquals(2, assertIncorrect(check(inTheMiddle)).line(), "the line of an error in the code");
		assertEquals(2, assertIncorrect(check(afterTheEnd)).line(), "the line of an error after the code");
	}

	static Stream<Arguments> lineEnds() {
		return Stream.of(arguments("LF", "\n"), arguments("CR LF", "\r\n"), arguments("CR", "\r"),
				arguments("U+2028", "\u2028"), arguments("U+2029", "\u2029"));
	}

	/**
	 * Each code ends its function, and most of them start another one, so that the text around the code is correct
	 * JavaScript again: after a function, a method or a function in parentheses. The code after the end of the function has
	 * no end in some of them, so a check that runs it does not give this result.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("codesThatCloseTheirFunction")
	void checkGivesIncorrectWithALineOfTheCodeWhenTheCodeClosesItsFunction(String code) {
		ScriptCheck.Incorrect result = assertIncorrect(check(code));

		assertNotNull(result.cause(), "the cause");
		assertNotNull(result.line(), "the line");
		assertTrue(result.line() >= 1 && result.line() <= code.lines().count(), "the line " + result.line());
	}

	static Stream<String> codesThatCloseTheirFunction() {
		return Stream.of("}\nx();\nfunction b() {", "}\nwhile (true) {}\nfunction b() {",
				"}; x(); const g = function () {", "}; while (true) {} {", "}\n{", "}() ; {", "}.name; {",
				"}, g = function () {", "}, g = x(), h = () => {", "} + x() + function () {",
				"}`a${x()}` + function () {", "}\nif (a) {", "}, g() {", "}, get g() {", "}, ...x(), h() {",
				"}, [x()]: function () {", "}, async *g() {", "}, b: {", "} }; x(); const p = { g() {",
				"} }; while (true) {} const p = { g() {", "}); x(); (function () {", "})(); x(); (function () {",
				"} } x(); function g() { {", "}", "}//", "} {", "return 5;\n}\nx();\nfunction b() {\nreturn 6;",
				"} /* a */ x(); function b() { //", "`}`; } x(); { `{`;");
	}

	/** Without the input, the same code is correct. */
	@Test
	void checkGivesTheErrorOnlyWhenTheCodeDeclaresAnInputAgain() {
		String code = "const a = 5;\nconst tickets = [];\nreturn tickets;";

		assertEquals(new ScriptCheck.Correct(), check(code, "users"));
		assertEquals(new ScriptCheck.Incorrect("invalid redefinition of parameter name", 2),
				check(code, "users", "tickets"));
	}

	/** QuickJS4J refuses such a code before QuickJS reads it, so there is no line. */
	@ParameterizedTest(name = "{index}")
	@MethodSource("codesWithTheCharacterZero")
	void checkGivesIncorrectWithoutALineWhenTheCodeHasTheCharacterZero(String code) {
		assertNull(assertIncorrect(check(code)).line(), "the line");
	}

	static Stream<String> codesWithTheCharacterZero() {
		return Stream.of("return 5;\u0000", "return 'a\u0000b';", "return 5; // a\u0000\nconst y = ;");
	}

	/** The cause repeats a word of the code. The other words of the code are not in the cause. */
	@Test
	void checkShowsNoOtherPartOfTheCodeInTheCauseAndNoPartInTheTextFormWhenTheCodeIsIncorrect() {
		ScriptCheck.Incorrect result = assertIncorrect(check("const key = 'Secret_1';\nif Secret_2 { Secret_3(); }"));

		assertEquals("Unexpected identifier 'Secret_2'", result.cause());
		assertFalse(result.toString().contains("Secret"), result.toString());
	}

	private static ScriptCheck.Incorrect assertIncorrect(ScriptCheck result) {
		return assertInstanceOf(ScriptCheck.Incorrect.class, result);
	}

	private static ScriptCheck check(String code, String... inputs) {
		return ENGINE.check(code, Stream.of(inputs).map(InputName::new).toList(), new WaitBudget(LONG_WAIT));
	}

}
