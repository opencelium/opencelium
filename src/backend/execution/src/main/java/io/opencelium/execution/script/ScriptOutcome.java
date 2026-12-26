package io.opencelium.execution.script;

/**
 * The result of 1 run of a script. The run record shows a failure to each OpenCelium user who can read it, so no result has
 * the text of an error: this text can hold a value of the run.
 */
public sealed interface ScriptOutcome {

	/** The script gave no value, so its node is incorrect. */
	sealed interface NoValue extends ScriptOutcome {

	}

	/**
	 * The script gave a value.
	 *
	 * @param json the value as a JSON text
	 */
	record Returned(String json) implements ScriptOutcome {

		/** Without the value: it can be a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "Returned[]";
		}

	}

	/**
	 * The code stopped with an error.
	 * <p>
	 * Only the outcome of {@link ScriptRunner} always has a standard name of JavaScript, and a line that the code has or
	 * none. A script engine can give the name as the code wrote it, and the code can put a value of the run into a name.
	 *
	 * @param error the name of the error, for example {@code TypeError}. The script runner gives {@code Error} for each name
	 *              that is no standard name.
	 * @param line  the number of the line in the code, from 1; {@code null} when the script engine gives none. The script
	 *              runner also gives {@code null} for a line that the code does not have.
	 */
	record Failed(String error, Integer line) implements NoValue {

		/** Without the name: it is possibly the one of the code, and a log line shows a record. */
		@Override
		public String toString() {
			return "Failed[line=" + line + "]";
		}

	}

	/** The code ended without an error, but it gave no value, or a value that has no JSON form. */
	record WrongResult() implements NoValue {

	}

	/**
	 * The script was above a limit, so the script engine stopped it before its end.
	 *
	 * @param limit the limit that stopped the script
	 * @param value the value of this limit, in the unit of its installation setting: seconds for the time, and MB for the
	 *              memory
	 */
	record AboveLimit(Limit limit, int value) implements NoValue {

	}

	/** A limit of 1 script. */
	enum Limit {

		/** The time of the run for 1 script, {@link ScriptLimits#maxScriptSeconds}. */
		TIME,

		/** The memory of the run for 1 script, {@link ScriptLimits#maxScriptMemoryMb}. */
		MEMORY,

		/**
		 * The memory that the process has for all of its scripts. It is the limit of a script only when it is smaller than
		 * the one of the run.
		 */
		PROCESS_MEMORY

	}

}
