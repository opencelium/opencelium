package io.opencelium.execution.script.quickjs;

import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.ScriptLimits;

/**
 * A script after its compile.
 *
 * @param bytecode the script as QuickJS runs it. Only our own compile makes it: QuickJS does not examine it again.
 * @param limits   the limits of the run for the script
 */
record QuickJsScript(byte[] bytecode, ScriptLimits limits) implements PreparedScript {

	@Override
	public long sizeInBytes() {
		return bytecode.length;
	}

	/** Without the script, because it holds each text of the code. */
	@Override
	public String toString() {
		return "QuickJsScript[bytes=" + bytecode.length + ", limits=" + limits + "]";
	}

}
