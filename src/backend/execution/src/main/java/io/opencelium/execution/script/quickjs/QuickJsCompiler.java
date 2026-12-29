package io.opencelium.execution.script.quickjs;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import io.opencelium.execution.script.InputName;
import io.roastedroot.quickjs4j.core.Engine;
import run.endive.wasm.WasmEngineException;

final class QuickJsCompiler {

	private QuickJsCompiler() {
	}

	/** Code that closes the function is correct in only 1 of the 2 forms. A save and a run must use the same check. */
	static CompileResult compile(String code, List<InputName> inputs, long memoryBytes) {
		CompileResult function = compiled(ScriptModule.asFunction(code, inputs), code, memoryBytes);
		if (!(function instanceof CompileResult.Compiled)) {
			return function;
		}
		// Only after the end of the first sandbox: the memory limit is for 1 sandbox at a time.
		CompileResult method = compiled(ScriptModule.asMethod(code, inputs), code, memoryBytes);
		return method instanceof CompileResult.Compiled ? function : method;
	}

	static byte[] compileOwnModule(String module, long memoryBytes) {
		if (compiled(module, module, memoryBytes) instanceof CompileResult.Compiled(byte[] bytecode)) {
			return bytecode;
		}
		throw new IllegalStateException("QuickJS does not accept a module of our own code.");
	}

	private static CompileResult compiled(String module, String code, long memoryBytes) {
		ByteArrayOutputStream errors = QuickJsSandbox.output();
		try (Engine engine = QuickJsSandbox.with(memoryBytes, () -> { }, errors).build()) {
			int compiled = engine.compileRaw(module.getBytes(StandardCharsets.UTF_8));
			return new CompileResult.Compiled(engine.readCompiled(compiled));
		}
		catch (IllegalArgumentException _) {
			// The exception holds the full code, so it must not go out. The error output has the cause without the
			// code.
			return new QuickJsErrorText(errors.toString(StandardCharsets.UTF_8)).resultFor(code);
		}
		catch (WasmEngineException ex) {
			if (QuickJsSandbox.isTooDeep(ex)) {
				return new CompileResult.AboveLimit();
			}
			throw ex;
		}
	}

}
