package io.opencelium.execution.script.quickjs;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.execution.script.CodeLines;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptOutcome;

/** A new version of QuickJS can change these texts, because they are for a person. So no other class must read them. */
record QuickJsErrorText(String output) {

	/** From the program around QuickJS. QuickJS itself gives the cause {@link #OUT_OF_MEMORY}. */
	private static final String NO_MORE_MEMORY = "memory allocation of ";

	static final String OUT_OF_MEMORY = "out of memory";

	/** The last position counts, because the text of a cause can repeat a text of the code. */
	private static final Pattern CAUSE_WITH_LINE = Pattern
		.compile("(?s).*?`Err` value: Error: (.*)\\n    at function\\.mjs:(\\d{1,9}):\\d+\\n.*");

	private static final Pattern CAUSE = Pattern.compile("(?s).*?`Err` value: Error: (.*?)\\s*\\nnote: .*");

	/** A text that the code runs with {@code eval} has another name. */
	private static final Pattern CALL_WITH_LINE = Pattern.compile("\\(function\\.mjs:(\\d{1,9}):\\d+\\)");

	/** From {@code JSON.stringify} and not from the code: our own code is the direct caller of this function. */
	private static final Pattern ERROR_OF_THE_JSON_TEXT = Pattern
		.compile("    at [^\\n]* \\(native\\)\\n    at [^\\n]* \\(function\\.mjs:1:\\d+\\)\\n?");

	private static final int LINES_BEFORE_THE_CODE = 1;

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

	static ScriptOutcome outcomeOf(String error) {
		int endOfTheName = error.indexOf('\n');
		String calls = error.substring(endOfTheName + 1);
		return ERROR_OF_THE_JSON_TEXT.matcher(calls).matches() ? new ScriptOutcome.WrongResult()
				: new ScriptOutcome.Failed(error.substring(0, endOfTheName), lineOfTheInnerCallIn(calls));
	}

	/** Our own code can be the inner call, for example in a function of {@code Date}: the next call then counts. */
	private static Integer lineOfTheInnerCallIn(String calls) {
		return CALL_WITH_LINE.matcher(calls)
			.results()
			.map(call -> Integer.parseInt(call.group(1)) - LINES_BEFORE_THE_CODE)
			.filter(line -> line >= 1)
			.findFirst()
			.orElse(null);
	}

	private static CompileResult result(String cause, Integer line) {
		return OUT_OF_MEMORY.equals(cause) ? new CompileResult.AboveLimit()
				: new CompileResult.Incorrect(new ScriptCheck.Incorrect(cause, line));
	}

	/** QuickJS finds a missing end after the last line of the code. */
	private static int lineIn(String code, int lineOfTheText) {
		return Math.clamp(lineOfTheText - LINES_BEFORE_THE_CODE, 1, CodeLines.in(code));
	}

	/** Without the output, which can hold a word of the code: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "QuickJsErrorText[]";
	}

}
