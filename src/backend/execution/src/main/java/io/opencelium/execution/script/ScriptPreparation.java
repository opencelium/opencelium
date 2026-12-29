package io.opencelium.execution.script;

public sealed interface ScriptPreparation {

	record Prepared(PreparedScript script) implements ScriptPreparation {

	}

	/** Without the cause, which can hold a word of the code: the run record shows this error. */
	record Incorrect(Integer line) implements ScriptPreparation {

	}

	record AboveLimit() implements ScriptPreparation {

	}

	record NoFreeThread() implements ScriptPreparation {

	}

}
