package io.opencelium.execution.script;

import java.util.Optional;
import java.util.Set;

import io.opencelium.common.workflow.Alias;

/** The name becomes a part of the JavaScript text of a script, so no other text must pass the constructor. */
public record InputName(String text) {

	private static final char HYPHEN = '-';

	/** Also {@code await}: the script engine reads each code as a part of a module, which reserves this word. */
	private static final Set<String> NO_VARIABLE = Set.of("break", "case", "catch", "class", "const", "continue",
			"debugger", "default", "delete", "do", "else", "enum", "export", "extends", "false", "finally", "for",
			"function", "if", "import", "in", "instanceof", "new", "null", "return", "super", "switch", "this", "throw",
			"true", "try", "typeof", "var", "void", "while", "with",
			"implements", "interface", "let", "package", "private", "protected", "public", "static", "yield",
			"eval", "arguments", "await");

	public InputName {
		if (!isInputName(text)) {
			throw new IllegalArgumentException("The text is not the name of an input of a script.");
		}
	}

	public static Optional<InputName> of(String text) {
		return isInputName(text) ? Optional.of(new InputName(text)) : Optional.empty();
	}

	private static boolean isInputName(String text) {
		return Alias.hasIdForm(text) && text.indexOf(HYPHEN) < 0 && !NO_VARIABLE.contains(text);
	}

}
