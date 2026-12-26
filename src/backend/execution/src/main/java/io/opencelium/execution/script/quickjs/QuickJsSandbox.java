package io.opencelium.execution.script.quickjs;

import java.io.ByteArrayOutputStream;
import java.util.List;

import io.roastedroot.quickjs4j.core.Engine;
import io.roastedroot.quickjs4j.core.JsonCodec;
import run.endive.log.Logger;
import run.endive.runtime.Memory;
import run.endive.runtime.WasmRuntimeException;
import run.endive.wasm.WasmEngineException;
import run.endive.wasm.types.MemoryLimits;

/**
 * The settings of each sandbox of QuickJS, for a compile and for a run: the largest memory, no line in the application log,
 * and a small limit for the outputs. A sandbox is for 1 compile or for 1 run, so no code finds a trace of another one.
 */
final class QuickJsSandbox {

	/** Far more than an error of the compiler needs. A longer output would use memory outside the sandbox. */
	private static final int MAX_OUTPUT_BYTES = 64 * 1024;

	private QuickJsSandbox() {
	}

	/**
	 * @param memoryBytes the largest memory of the sandbox
	 * @param refusal     runs each time when the sandbox does not get the memory that it asks for
	 * @param errors      gets the error output, an object of {@link #output()}
	 */
	static Engine.Builder with(long memoryBytes, Runnable refusal, ByteArrayOutputStream errors) {
		return Engine.builder()
			.withJsonCodec(new PlainText())
			.withLogger(new NoLog())
			.withStdout(output())
			.withStderr(errors)
			.withMemoryFactory(limits -> memory(limits, memoryBytes, refusal));
	}

	/** @return an output that keeps the first {@value #MAX_OUTPUT_BYTES} bytes and drops the others */
	static ByteArrayOutputStream output() {
		return new LimitedOutput();
	}

	private static Memory memory(MemoryLimits limits, long memoryBytes, Runnable refusal) {
		int pages = (int) Math.min(limits.maximumPages(), memoryBytes / Memory.PAGE_SIZE);
		return new SandboxMemory(new MemoryLimits(limits.initialPages(), pages), refusal);
	}

	/**
	 * QuickJS has its stack at the start of the memory of the sandbox. Code with too many levels, or with too many calls in
	 * each other, thus gets to an address below zero, or it fills the stack of the thread first.
	 */
	static boolean isTooDeep(WasmEngineException failure) {
		return failure.getCause() instanceof StackOverflowError
				|| failure instanceof WasmRuntimeException && String.valueOf(failure.getMessage()).contains("address: -");
	}

	/**
	 * A host function gives and gets 1 text, and the 2 sides give it to each other as it is. Our own code in the sandbox
	 * reads the inputs as JSON itself, so a second JSON form around the text would only use memory.
	 */
	private static final class PlainText implements JsonCodec {

		@Override
		public String toJson(Object value, Class<?> type) {
			return (String) value;
		}

		@Override
		public List<Object> fromJsonArray(String text, List<Class<?>> types) {
			return types.isEmpty() ? List.of() : List.of(text);
		}

	}

	/** Keeps the sandbox from the application log: a log line of it could hold a part of the code or an input. */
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

	private static final class LimitedOutput extends ByteArrayOutputStream {

		@Override
		public synchronized void write(int character) {
			if (count < MAX_OUTPUT_BYTES) {
				super.write(character);
			}
		}

		@Override
		public synchronized void write(byte[] text, int offset, int length) {
			super.write(text, offset, Math.min(length, MAX_OUTPUT_BYTES - count));
		}

	}

}
