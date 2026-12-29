package io.opencelium.execution.script.quickjs;

import io.opencelium.execution.script.ScriptCheck;

sealed interface CompileResult {

	record Compiled(byte[] bytecode) implements CompileResult {

	}

	record Incorrect(ScriptCheck.Incorrect error) implements CompileResult {

	}

	record AboveLimit() implements CompileResult {

	}

}
