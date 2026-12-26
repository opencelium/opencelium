package io.opencelium.execution.script;

import java.util.Optional;
import java.util.Set;

import io.opencelium.common.workflow.Alias;

/**
 * The name of 1 input of a script. The code reads the input as a variable with this name, so the name becomes a part of
 * the JavaScript text that the script engine reads. The constructor thus refuses each text that is no input name.
 * <p>
 * An input name has 1 to 100 characters: an ASCII letter first, and then ASCII letters, digits and {@code _}. It is not a
 * reserved word of the strict mode of JavaScript, and it is not {@code eval}, {@code arguments} or {@code await}. Capital
 * letters and small letters are different.
 *
 * @param text the name, as the code of the script has it
 */
public record InputName(String text) {

	/** An ID can have this character. In JavaScript it is the minus sign, so it ends the name of a variable. */
	private static final char HYPHEN = '-';

	/**
	 * The words that are no variable in the code of a script: the reserved words, then the ones that only the strict mode
	 * reserves, then the 2 names that the strict mode refuses for a variable, and then the word that a module reserves,
	 * because the script engine reads each code as a part of a module.
	 */
	private static final Set<String> NO_VARIABLE = Set.of("break", "case", "catch", "class", "const", "continue",
			"debugger", "default", "delete", "do", "else", "enum", "export", "extends", "false", "finally", "for",
			"function", "if", "import", "in", "instanceof", "new", "null", "return", "super", "switch", "this", "throw",
			"true", "try", "typeof", "var", "void", "while", "with",
			"implements", "interface", "let", "package", "private", "protected", "public", "static", "yield",
			"eval", "arguments", "await");

	/** @throws IllegalArgumentException when the text is no input name; the message does not show the text */
	public InputName {
		if (!isInputName(text)) {
			throw new IllegalArgumentException("The text is not the name of an input of a script.");
		}
	}

	/**
	 * @param text a text from outside, for example a key of the field {@code inputs} of a script node
	 * @return the input name; empty when the text is no input name
	 */
	public static Optional<InputName> of(String text) {
		return isInputName(text) ? Optional.of(new InputName(text)) : Optional.empty();
	}

	/** An input name has the form of an ID without a hyphen. */
	private static boolean isInputName(String text) {
		return Alias.hasIdForm(text) && text.indexOf(HYPHEN) < 0 && !NO_VARIABLE.contains(text);
	}

}
