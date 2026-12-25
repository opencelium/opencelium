package io.opencelium.execution.script;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The name of an input of a script is a variable in its code. It has the form of an ID without a hyphen: 1 to 100
 * characters, an ASCII letter first, and then ASCII letters, digits and {@code _}. It is not a reserved word of the strict
 * mode of JavaScript, and not {@code eval} or {@code arguments}. JavaScript tells capital letters from small letters, so
 * {@code Class} is no reserved word.
 */
class InputNameTest {

	/** The last 4 names have a meaning only at some places of JavaScript, so a variable can have them. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "tickets", "a", "Z", "raw_2", "a_", "openTickets2", "Class", "LET", "Eval", "classes", "newId",
			"async", "of", "get", "await" })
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

	/** The words from {@code implements} on are reserved only in the strict mode. The last 2 words are the other names. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do",
			"else", "enum", "export", "extends", "false", "finally", "for", "function", "if", "import", "in", "instanceof",
			"new", "null", "return", "super", "switch", "this", "throw", "true", "try", "typeof", "var", "void", "while",
			"with",
			"implements", "interface", "let", "package", "private", "protected", "public", "static", "yield",
			"eval", "arguments" })
	void ofGivesNothingAndTheConstructorRefusesWhenTheStrictModeDoesNotPermitTheNameOfAVariable(String word) {
		assertEquals(Optional.empty(), InputName.of(word));
		assertThrows(IllegalArgumentException.class, () -> new InputName(word));
	}

}
