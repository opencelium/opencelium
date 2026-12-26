package io.opencelium.execution.script.quickjs;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptCheck;
import io.roastedroot.quickjs4j.core.Engine;
import io.roastedroot.quickjs4j.core.JsonCodec;
import run.endive.log.Logger;
import run.endive.runtime.ByteArrayMemory;
import run.endive.runtime.Memory;
import run.endive.runtime.WasmRuntimeException;
import run.endive.wasm.WasmEngineException;
import run.endive.wasm.types.MemoryLimits;

/**
 * Examines the code of a script with the compiler of QuickJS on the current thread, and runs nothing. An interrupt of the
 * thread stops it with an exception of the sandbox.
 * <p>
 * Each code is compiled 2 times: as the body of a function and as the body of a method. Code that closes the function and
 * makes correct JavaScript with the text after it is not correct as a method too, because the 2 forms permit different text
 * after the closing brace. The object with the method is the value of a variable, because QuickJS refuses some correct
 * code after a parenthesis.
 * <p>
 * Each compile has its own sandbox with {@link #MEMORY_LIMIT_BYTES} of memory, so no code finds a trace of another one.
 */
final class QuickJsCompiler {

	/** The largest memory of a sandbox. */
	static final int MEMORY_LIMIT_BYTES = 32 * 1024 * 1024;

	private static final int MEMORY_LIMIT_PAGES = MEMORY_LIMIT_BYTES / Memory.PAGE_SIZE;

	private QuickJsCompiler() {
	}

	/**
	 * @return {@link ScriptCheck.Correct}, {@link ScriptCheck.Incorrect} or {@link ScriptCheck.AboveLimit}, the last one for
	 *         the memory and the depth
	 */
	static ScriptCheck examine(String code, List<InputName> inputs) {
		String parameters = inputs.stream().map(InputName::text).collect(Collectors.joining(", "));
		// The code starts in the second line of each form, and QuickJsErrorText counts with that.
		String body = "script(" + parameters + ") {\n" + code + "\n}";
		ScriptCheck asFunction = compile("function " + body, code);
		return asFunction instanceof ScriptCheck.Correct ? compile("const script = { " + body + " };", code) : asFunction;
	}

	private static ScriptCheck compile(String module, String code) {
		ByteArrayOutputStream errors = new ByteArrayOutputStream();
		try (Engine engine = Engine.builder()
			.withJsonCodec(new NoValues())
			.withLogger(new NoLog())
			.withStderr(errors)
			.withMemoryFactory(QuickJsCompiler::memory)
			.build()) {
			engine.compileRaw(module.getBytes(StandardCharsets.UTF_8));
			return new ScriptCheck.Correct();
		}
		catch (IllegalArgumentException _) {
			// The exception holds the full code. The error output has the cause without the code.
			return new QuickJsErrorText(errors.toString(StandardCharsets.UTF_8)).resultFor(code);
		}
		catch (WasmEngineException ex) {
			if (isTooDeep(ex)) {
				return new ScriptCheck.AboveLimit();
			}
			throw ex;
		}
	}

	private static Memory memory(MemoryLimits limits) {
		return new ByteArrayMemory(
				new MemoryLimits(limits.initialPages(), Math.min(limits.maximumPages(), MEMORY_LIMIT_PAGES)));
	}

	/**
	 * QuickJS has its stack at the start of the memory of the sandbox. Code with too many levels thus gets to an address
	 * below zero, or it fills the stack of the thread first.
	 */
	private static boolean isTooDeep(WasmEngineException failure) {
		return failure.getCause() instanceof StackOverflowError
				|| failure instanceof WasmRuntimeException && String.valueOf(failure.getMessage()).contains("address: -");
	}

	/** QuickJS4J starts only with a codec for the values of a run. A check runs no code, so it has no values. */
	private static final class NoValues implements JsonCodec {

		private static final String NO_VALUES = "The check of a script has no values.";

		@Override
		public String toJson(Object value, Class<?> type) {
			throw new IllegalStateException(NO_VALUES);
		}

		@Override
		public List<Object> fromJsonArray(String json, List<Class<?>> types) {
			throw new IllegalStateException(NO_VALUES);
		}

	}

	/** Keeps the sandbox from the application log: a log line of it could hold a part of the code. */
	private static final class NoLog implements Logger {

		@Override
		public void log(Level level, String message, Throwable failure) {
			// No line goes out.
		}

		@Override
		public boolean isLoggable(Level level) {
			return false;
		}

	}

}
