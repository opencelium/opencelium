package io.opencelium.execution.script;

/** The result of 1 run of a script. */
public sealed interface ScriptOutcome {

	/**
	 * The script gave a value.
	 *
	 * @param json the value as a JSON text
	 */
	record Returned(String json) implements ScriptOutcome {

	}

	/** The script gave no value that has a JSON form, or it stopped before its end. */
	record Failed() implements ScriptOutcome {

	}

}
