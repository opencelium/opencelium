package io.opencelium.execution.script;

public sealed interface ScriptCheck {

	record Correct() implements ScriptCheck {

	}

	/** {@code line} is {@code null} for an error without a place, and both are {@code null} for an unknown text. */
	record Incorrect(String cause, Integer line) implements ScriptCheck {

		/** Without the cause, which can hold a word of the code: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Incorrect[line=" + line + "]";
		}

	}

	record AboveLimit() implements ScriptCheck {

	}

	record NoFreeThread() implements ScriptCheck {

	}

}
