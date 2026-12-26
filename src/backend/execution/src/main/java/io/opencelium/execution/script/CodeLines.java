package io.opencelium.execution.script;

import java.util.regex.Pattern;

/** Counts the lines of the code of a script as JavaScript does. */
public final class CodeLines {

	/** The line ends of JavaScript. */
	private static final Pattern LINE_END = Pattern.compile("\\r\\n|[\\n\\r\\u2028\\u2029]");

	private CodeLines() {
	}

	/** @return the number of lines, 1 or more; an empty code has 1 line too */
	public static int in(String code) {
		return 1 + (int) LINE_END.matcher(code).results().count();
	}

}
