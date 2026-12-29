package io.opencelium.execution.script;

public sealed interface ScriptOutcome {

	sealed interface NoValue extends ScriptOutcome {

	}

	record Returned(String json) implements ScriptOutcome {

		/** Without the value: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Returned[]";
		}

	}

	/** Without the text of the error, which can hold a value of the run: the run record shows this result. */
	record Failed(String error, Integer line) implements NoValue {

		/** Without the name: the code can put a value of the run into it. */
		@Override
		public String toString() {
			return "Failed[line=" + line + "]";
		}

	}

	record WrongResult() implements NoValue {

	}

	/** {@code value} is in seconds for {@link Limit#TIME}, and in MB for the other limits. */
	record AboveLimit(Limit limit, int value) implements NoValue {

	}

	enum Limit {

		TIME,

		MEMORY,

		PROCESS_MEMORY

	}

}
