package io.opencelium.execution.script.quickjs;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import io.opencelium.execution.script.InputName;
import io.roastedroot.quickjs4j.core.Engine;
import run.endive.wasm.WasmEngineException;

/**
 * Compiles the code of a script with QuickJS on the current thread, and runs nothing. An interrupt of the thread stops it
 * with an exception of the sandbox.
 * <p>
 * Each code is compiled 2 times: as the body of a function and as the body of a method. Code that closes the function and
 * makes correct JavaScript with the text after it is not correct as a method too, because the 2 forms permit different text
 * after the closing brace. The object with the method is the value of a variable, because QuickJS refuses some correct
 * code after a parenthesis. A run uses the function.
 * <p>
 * Each compile has its own sandbox. The 2 sandboxes of a code do not exist at the same time, so the memory limit of 1
 * sandbox is also the one of the examination.
 */
final class QuickJsCompiler {

	private QuickJsCompiler() {
	}

	/**
	 * The check at a save and the preparation of a run use this method, so they accept the same code.
	 *
	 * @param memoryBytes the largest memory of a sandbox
	 */
	static CompileResult compile(String code, List<InputName> inputs, long memoryBytes) {
		CompileResult function = compiled(ScriptModule.asFunction(code, inputs), code, memoryBytes);
		if (!(function instanceof CompileResult.Compiled)) {
			return function;
		}
		CompileResult method = compiled(ScriptModule.asMethod(code, inputs), code, memoryBytes);
		return method instanceof CompileResult.Compiled ? function : method;
	}

	/**
	 * Compiles a module that is only our own code.
	 *
	 * @throws IllegalStateException when QuickJS refuses the module, so it has a defect
	 */
	static byte[] compileOwnModule(String module, long memoryBytes) {
		if (compiled(module, module, memoryBytes) instanceof CompileResult.Compiled(byte[] bytecode)) {
			return bytecode;
		}
		throw new IllegalStateException("QuickJS does not accept a module of our own code.");
	}

	private static CompileResult compiled(String module, String code, long memoryBytes) {
		ByteArrayOutputStream errors = QuickJsSandbox.output();
		// The error output tells when a compile has no memory.
		try (Engine engine = QuickJsSandbox.with(memoryBytes, () -> { }, errors).build()) {
			int compiled = engine.compileRaw(module.getBytes(StandardCharsets.UTF_8));
			return new CompileResult.Compiled(engine.readCompiled(compiled));
		}
		catch (IllegalArgumentException _) {
			// The exception holds the full code. The error output has the cause without the code.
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
