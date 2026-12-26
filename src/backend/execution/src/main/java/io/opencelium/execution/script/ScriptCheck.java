package io.opencelium.execution.script;

/**
 * The result of the check of 1 code. The cause of an error can hold a word of the code, so no result shows it in its text
 * form.
 */
public sealed interface ScriptCheck {

	/** The code is the body of a function. */
	record Correct() implements ScriptCheck {

	}

	/**
	 * The code has a syntax error, or it closes its function.
	 *
	 * @param cause the first error, as the script engine gives it, with each length; {@code null} when its text has a form
	 *              that the implementation does not know
	 * @param line  the number of the line in the code, from 1 to the number of its lines; {@code null} when the script
	 *              engine gives none, for example for an error in a regular expression, and always without a cause
	 */
	record Incorrect(String cause, Integer line) implements ScriptCheck {

		/** Shows the line only. */
		@Override
		public String toString() {
			return "Incorrect[line=" + line + "]";
		}

	}

	/** The check was above its limit of time or memory, or the code is too deep for the script engine. */
	record AboveLimit() implements ScriptCheck {

	}

	/**
	 * No thread or no memory was free in the time that the caller could wait, so the script engine did not examine the code.
	 */
	record NoFreeThread() implements ScriptCheck {

	}

}
