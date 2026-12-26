package io.opencelium.execution.script.quickjs;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.execution.script.CodeLines;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptOutcome;

/**
 * The texts of QuickJS about an error. They are for a person, and a new version of QuickJS can change them, so this is the
 * only class that reads them.
 * <p>
 * An object of this record is the error output after a compile that failed. It has a fixed start, then the cause, then the
 * position when QuickJS knows it, and then a fixed note:
 *
 * <pre>
 * called `Result::unwrap()` on an `Err` value: Error: unexpected token in expression: ';'
 *     at function.mjs:3:1
 *
 * note: run with ...
 * </pre>
 *
 * An error during a run has 1 line for each call on the stack, from the inner call to the outer one. The calls of our own
 * code are in line 1:
 *
 * <pre>
 *     at getTime (native)
 *     at getHours (function.mjs:1:5230)
 *     at script (function.mjs:3:12)
 *     at &lt;anonymous&gt; (function.mjs:1:201)
 * </pre>
 *
 * The cause and the name of a function can hold a word of the code, so the text form of this record does not show the
 * output.
 *
 * @param output the full error output
 */
record QuickJsErrorText(String output) {

	/** The start of the output when the program around QuickJS gets no more memory. Then there is no cause. */
	private static final String NO_MORE_MEMORY = "memory allocation of ";

	/** The cause when QuickJS itself gets no more memory. The cause of a pattern can have more text after it. */
	static final String OUT_OF_MEMORY = "out of memory";

	/** The cause and the line. The last position counts, because the text of a cause can repeat a text of the code. */
	private static final Pattern CAUSE_WITH_LINE = Pattern
		.compile("(?s).*?`Err` value: Error: (.*)\\n    at function\\.mjs:(\\d{1,9}):\\d+\\n.*");

	private static final Pattern CAUSE = Pattern.compile("(?s).*?`Err` value: Error: (.*?)\\s*\\nnote: .*");

	/** A call in the text that QuickJS reads, with its line. A text that the code runs with {@code eval} has another name. */
	private static final Pattern CALL_WITH_LINE = Pattern.compile("\\(function\\.mjs:(\\d{1,9}):\\d+\\)");

	/**
	 * The calls of an error that comes from the function for the JSON text of the result, and not from the code: our own
	 * code called this function, and nothing is between the 2.
	 */
	private static final Pattern ERROR_OF_THE_JSON_TEXT = Pattern
		.compile("    at [^\\n]* \\(native\\)\\n    at [^\\n]* \\(function\\.mjs:1:\\d+\\)\\n?");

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

	/**
	 * @param error the error of a script as our own code gives it: the error name, a line end, and the calls on the stack.
	 *              The code can change both parts.
	 * @return {@link ScriptOutcome.WrongResult} when the result has no JSON form; else the error of the code, with the name
	 *         as the code has it. The line is the one of the inner call in the code, and {@code null} without such a line.
	 */
	static ScriptOutcome outcomeOf(String error) {
		int endOfTheName = error.indexOf('\n');
		String calls = error.substring(endOfTheName + 1);
		return ERROR_OF_THE_JSON_TEXT.matcher(calls).matches() ? new ScriptOutcome.WrongResult()
				: new ScriptOutcome.Failed(error.substring(0, endOfTheName), lineOfTheInnerCallIn(calls));
	}

	/**
	 * Our own code can be the inner call, for example in a function of {@code Date}. The next call in the code of the script
	 * is then the place of the error. QuickJS also gives the first line of its text when it does not know the line of an
	 * error in the code.
	 */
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

	/** QuickJS finds a missing end after the last line of the code. Then the last line is the place of the error. */
	private static int lineIn(String code, int lineOfTheText) {
		return Math.clamp(lineOfTheText - LINES_BEFORE_THE_CODE, 1, CodeLines.in(code));
	}

	/** Does not show the output. */
	@Override
	public String toString() {
		return "QuickJsErrorText[]";
	}

}
