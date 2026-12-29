package io.opencelium.execution.script.quickjs;

import io.opencelium.execution.script.ScriptOutcome;

sealed interface RunResult {

	record Ended(ScriptOutcome outcome) implements RunResult {

	}

	record AboveMemory() implements RunResult {

	}

	record Stopped() implements RunResult {

	}

}
