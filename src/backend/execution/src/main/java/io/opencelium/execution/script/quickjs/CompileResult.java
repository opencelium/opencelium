package io.opencelium.execution.script.quickjs;

import io.opencelium.execution.script.ScriptCheck;

/** The result of the compile of 1 code. No text form shows a part of the code. */
sealed interface CompileResult {

	/**
	 * The code is the body of a function.
	 *
	 * @param bytecode the code and our own code around it, as QuickJS runs them
	 */
	record Compiled(byte[] bytecode) implements CompileResult {

	}

	/** @param error the error of the code, whose cause can hold a word of the code */
	record Incorrect(ScriptCheck.Incorrect error) implements CompileResult {

	}

	/** The compile needs more memory than the sandbox has, or the code is too deep for the sandbox. */
	record AboveLimit() implements CompileResult {

	}

}
