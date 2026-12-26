package io.opencelium.execution.script.quickjs;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.execution.script.ScriptCheck;

/**
 * The error output of QuickJS after a compile that failed. It is a text for a person, and a new version of QuickJS can
 * change it, so this is the only class that reads it. It has a fixed start, then the cause, then the position when QuickJS
 * knows it, and then a fixed note:
 *
 * <pre>
 * called `Result::unwrap()` on an `Err` value: Error: unexpected token in expression: ';'
 *     at function.mjs:3:1
 *
 * note: run with ...
 * </pre>
 *
 * The cause can hold a word of the code, so the text form of this record does not show the output.
 *
 * @param output the full error output
 */
record QuickJsErrorText(String output) {

	/** The start of the output when the program around QuickJS gets no more memory. Then there is no cause. */
	private static final String NO_MORE_MEMORY = "memory allocation of ";

	/** The cause when QuickJS itself gets no more memory. */
	private static final String OUT_OF_MEMORY = "out of memory";

	/** The cause and the line. The last position counts, because the text of a cause can repeat a text of the code. */
	private static final Pattern CAUSE_WITH_LINE = Pattern
		.compile("(?s).*?`Err` value: Error: (.*)\\n    at function\\.mjs:(\\d{1,9}):\\d+\\n.*");

	private static final Pattern CAUSE = Pattern.compile("(?s).*?`Err` value: Error: (.*?)\\s*\\nnote: .*");

	/** The line ends of JavaScript. */
	private static final Pattern LINE_END = Pattern.compile("\\r\\n|[\\n\\r\\u2028\\u2029]");

	/** The number of lines before the code in the text that QuickJS reads. */
	private static final int LINES_BEFORE_THE_CODE = 1;

	/**
	 * @param code the code that QuickJS refused, as the OpenCelium user wrote it
	 * @return {@link CompileResult.AboveLimit} when the memory was not sufficient; for an output of an unknown form,
	 *         {@link CompileResult.Incorrect} without a cause
	 */
	CompileResult resultFor(String code) {
		if (output.startsWith(NO_MORE_MEMORY)) {
			return new CompileResult.AboveLimit();
		}
		Matcher withLine = CAUSE_WITH_LINE.matcher(output);
		if (withLine.matches()) {
			return result(withLine.group(1), lineIn(code, Integer.parseInt(withLine.group(2))));
		}
		Matcher withoutLine = CAUSE.matcher(output);
		return result(withoutLine.matches() ? withoutLine.group(1) : null, null);
	}

	private static CompileResult result(String cause, Integer line) {
		return OUT_OF_MEMORY.equals(cause) ? new CompileResult.AboveLimit()
				: new CompileResult.Incorrect(new ScriptCheck.Incorrect(cause, line));
	}

	/** QuickJS finds a missing end after the last line of the code. Then the last line is the place of the error. */
	private static int lineIn(String code, int lineOfTheText) {
		int lines = 1 + (int) LINE_END.matcher(code).results().count();
		return Math.clamp(lineOfTheText - LINES_BEFORE_THE_CODE, 1, lines);
	}

	/** Does not show the output. */
	@Override
	public String toString() {
		return "QuickJsErrorText[]";
	}

}
