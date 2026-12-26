package io.opencelium.execution.script;

/**
 * The result of the preparation of 1 code for a run. The run record shows the error of a code to each OpenCelium user who
 * can read it, so no result has the cause of an error: the cause can hold a word of the code.
 */
public sealed interface ScriptPreparation {

	/**
	 * The code is the body of a function, and the script engine can run it.
	 *
	 * @param script the script that the same script engine can run
	 */
	record Prepared(PreparedScript script) implements ScriptPreparation {

		/** The code without its prepared script. */
		public Prepared() {
			this(null);
		}

	}

	/**
	 * The code has a syntax error, or it closes its function.
	 *
	 * @param line the number of the line in the code, from 1 to the number of its lines; {@code null} when the script engine
	 *             gives none, for example for an error in a regular expression
	 */
	record Incorrect(Integer line) implements ScriptPreparation {

	}

	/** The preparation was above a limit of time or memory, or the code is too deep for the script engine. */
	record AboveLimit() implements ScriptPreparation {

	}

	/**
	 * No thread or no memory was free in the time that the caller could wait, so the script engine did not examine the code.
	 */
	record NoFreeThread() implements ScriptPreparation {

	}

}
