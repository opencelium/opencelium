package io.opencelium.execution.script.quickjs;

import io.opencelium.execution.script.ScriptOutcome;

/** The result of 1 run of a script in a sandbox. */
sealed interface RunResult {

	/** @param outcome the value of the script or its failure, which is no limit */
	record Ended(ScriptOutcome outcome) implements RunResult {

	}

	/** The script, its inputs or its result need more memory than the script has. */
	record AboveMemory() implements RunResult {

	}

}
