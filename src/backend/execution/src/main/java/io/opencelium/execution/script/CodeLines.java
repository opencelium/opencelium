package io.opencelium.execution.script;

import java.util.List;
import java.util.regex.Pattern;

public final class CodeLines {

	/** The line ends of JavaScript: {@code String.lines()} does not know the last 2. */
	private static final Pattern LINE_END = Pattern.compile("\\r\\n|[\\n\\r\\u2028\\u2029]");

	private CodeLines() {
	}

	public static int in(String code) {
		return 1 + (int) LINE_END.matcher(code).results().count();
	}

	/** Without the line ends, and with each empty line, also at the end. */
	public static List<String> of(String code) {
		return List.of(LINE_END.split(code, -1));
	}

}
