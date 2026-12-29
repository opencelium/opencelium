package io.opencelium.execution.script.quickjs;

import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.ScriptLimits;

/** {@code bytecode} must come only from our own compile, because QuickJS does not examine it again. */
record QuickJsScript(byte[] bytecode, ScriptLimits limits) implements PreparedScript {

	@Override
	public long sizeInBytes() {
		return bytecode.length;
	}

	/** Without the bytecode, because it holds each text of the code. */
	@Override
	public String toString() {
		return "QuickJsScript[bytes=" + bytecode.length + ", limits=" + limits + "]";
	}

}
