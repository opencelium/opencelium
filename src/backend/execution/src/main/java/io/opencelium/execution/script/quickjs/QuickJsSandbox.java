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

final class QuickJsSandbox {

	/** A longer output would use memory outside the sandbox. */
	private static final int MAX_OUTPUT_BYTES = 64 * 1024;

	private QuickJsSandbox() {
	}

	/** The caller must use a sandbox for only 1 compile or 1 run: no code must find a trace of another one. */
	static Engine.Builder with(long memoryBytes, Runnable refusal, ByteArrayOutputStream errors) {
		return Engine.builder()
			.withJsonCodec(new PlainText())
			.withLogger(new NoLog())
			.withStdout(output())
			.withStderr(errors)
			.withMemoryFactory(limits -> memory(limits, memoryBytes, refusal));
	}

	static ByteArrayOutputStream output() {
		return new LimitedOutput();
	}

	private static Memory memory(MemoryLimits limits, long memoryBytes, Runnable refusal) {
		int pages = (int) Math.min(limits.maximumPages(), memoryBytes / Memory.PAGE_SIZE);
		return new SandboxMemory(new MemoryLimits(limits.initialPages(), pages), refusal);
	}

	/** The stack of QuickJS is at the start of its memory, so too many levels lead to an address below zero. */
	static boolean isTooDeep(WasmEngineException failure) {
		return failure.getCause() instanceof StackOverflowError
				|| failure instanceof WasmRuntimeException && String.valueOf(failure.getMessage()).contains("address: -");
	}

	/** Our own code reads the inputs as JSON itself, so a second JSON form around them would only use memory. */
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

	/** A log line of the sandbox could hold a part of the code or an input. */
	private static final class NoLog implements Logger {

		@Override
		public void log(Level level, String message, Throwable failure) {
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
