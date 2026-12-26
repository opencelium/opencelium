package io.opencelium.execution.script;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The name of an input of a script is a variable in its code. It has the form of an ID without a hyphen: 1 to 100
 * characters, an ASCII letter first, and then ASCII letters, digits and {@code _}. It is not a reserved word of the strict
 * mode of JavaScript, and not {@code eval}, {@code arguments} or {@code await}. JavaScript tells capital letters from small
 * letters, so {@code Class} is no reserved word. {@code await} is reserved in a module, and the script engine reads each
 * code as one. The script engine agrees with these rules: it compiles a function with a parameter of each kind of correct
 * name, and it compiles none with a parameter that has a reserved word or one of the 3 other names as its name.
 */
class InputNameTest {

	@AutoClose
	private static final QuickJsScriptEngine ENGINE = new QuickJsScriptEngine();

	/** The last 3 names have a meaning only at some places of JavaScript, so a variable can have them. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "tickets", "a", "Z", "raw_2", "a_", "openTickets2", "Class", "LET", "Eval", "classes", "newId",
			"async", "of", "get" })
	void ofGivesTheInputNameWhenTheTextIsACorrectName(String text) {
		assertEquals(Optional.of(new InputName(text)), InputName.of(text));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", " ", "my-input", "_raw", "$raw", "1st", "a.b", "a b", " raw", "raw ", "raw\n", "a$",
			"größe", "a)", "a,b", "a=1", "{a}", "a/**/", "\\u0061" })
	void ofGivesNothingAndTheConstructorRefusesWhenTheTextDoesNotHaveTheForm(String text) {
		assertEquals(Optional.empty(), InputName.of(text));
		assertThrows(IllegalArgumentException.class, () -> new InputName(text));
	}

	@Test
	void ofGivesTheInputNameOnlyWhenTheTextHas100CharactersOrLess() {
		String longest = "a".repeat(100);

		assertEquals(Optional.of(new InputName(longest)), InputName.of(longest));
		assertEquals(Optional.empty(), InputName.of(longest + "a"));
		assertThrows(IllegalArgumentException.class, () -> new InputName(longest + "a"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("wordsThatAreNoVariable")
	void ofGivesNothingAndTheConstructorRefusesWhenTheStrictModeDoesNotPermitTheNameOfAVariable(String word) {
		assertEquals(Optional.empty(), InputName.of(word));
		assertThrows(IllegalArgumentException.class, () -> new InputName(word));
	}

	/** The names of variables that JavaScript knows, for example {@code undefined}, are correct names of a parameter. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "tickets", "a", "Z", "raw_2", "a_", "openTickets2", "Class", "LET", "Eval", "classes", "newId",
			"async", "of", "get", "set", "from", "as", "target", "undefined", "NaN", "globalThis", "constructor" })
	void checkGivesCorrectWhenTheCodeReadsAnInputWithTheName(String name) {
		assertEquals(new ScriptCheck.Correct(), check("return " + name + ";", List.of(new InputName(name))));
	}

	/** No input can have such a name, so the code declares the parameter in a function of its own. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("wordsThatAreNoVariable")
	void checkGivesIncorrectWhenAParameterHasARefusedWordAsItsName(String word) {
		assertInstanceOf(ScriptCheck.Incorrect.class,
				check("const f = function (" + word + ") { return 5; };", List.of()));
	}

	/** The words from {@code implements} on are reserved only in the strict mode. The last 3 words are the other names. */
	static List<String> wordsThatAreNoVariable() {
		return List.of("break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do",
				"else", "enum", "export", "extends", "false", "finally", "for", "function", "if", "import", "in",
				"instanceof", "new", "null", "return", "super", "switch", "this", "throw", "true", "try", "typeof", "var",
				"void", "while", "with",
				"implements", "interface", "let", "package", "private", "protected", "public", "static", "yield",
				"eval", "arguments", "await");
	}

	private static ScriptCheck check(String code, List<InputName> inputs) {
		return ENGINE.check(code, inputs, new WaitBudget(Duration.ofSeconds(10)));
	}

}
