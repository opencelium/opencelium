package io.opencelium.execution.script.quickjs;

import java.time.ZoneId;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;

import io.opencelium.execution.script.ScriptOutcome;
import io.roastedroot.quickjs4j.core.Builtins;
import io.roastedroot.quickjs4j.core.Engine;
import io.roastedroot.quickjs4j.core.GuestException;
import run.endive.runtime.WasmInterruptedException;
import run.endive.wasm.WasmEngineException;

final class QuickJsRun {

	/** 1 in the JVM, and 3 in the sandbox: as UTF-8, as a text of JavaScript and as the values of the inputs. */
	private static final int COPIES_OF_THE_INPUTS = 4;

	/** The sandbox itself fails then, so the name is the one that JavaScript has for this error. */
	private static final RunResult TOO_MANY_CALLS = new RunResult.Ended(new ScriptOutcome.Failed("RangeError", null));

	private QuickJsRun() {
	}

	static RunResult of(byte[] bytecode, ZoneId timeZone, LongFunction<Optional<String>> inputs, BooleanSupplier stopped,
			long memoryBytes) {
		Optional<String> written = inputs.apply(memoryBytes / COPIES_OF_THE_INPUTS);
		// The text can then be missing because of the interrupt, and not because it is too long.
		if (Thread.currentThread().isInterrupted()) {
			throw new CancellationException();
		}
		// Only now, because the write of large inputs needs time, and the stop can come during it.
		if (stopped.getAsBoolean()) {
			return new RunResult.Stopped();
		}
		// The JVM keeps the text of the inputs until the end of the script, so the sandbox gets only the rest of the
		// memory.
		return written.filter(text -> bytesDuringTheChangeIntoUtf8(text) <= memoryBytes)
			.map(text -> inASandbox(bytecode, timeZone, text, memoryBytes - bytesOf(text)))
			.orElseGet(RunResult.AboveMemory::new);
	}

	private static long bytesOf(String text) {
		return largestCharacterOf(text) <= 0xFF ? text.length() : 2L * text.length();
	}

	/** Java first writes into a buffer with space for the longest form of each character, except for ASCII. */
	private static long bytesDuringTheChangeIntoUtf8(String text) {
		int largest = largestCharacterOf(text);
		int bufferBytes = largest < 0x80 ? 0 : largest <= 0xFF ? 2 : 3;
		return bytesOf(text) + (long) bufferBytes * text.length() + utf8BytesOf(text);
	}

	private static int largestCharacterOf(String text) {
		return text.chars().max().orElse(0);
	}

	private static long utf8BytesOf(String text) {
		return text.chars()
			.mapToLong(character -> character < 0x80 ? 1 : character < 0x800 || Character.isSurrogate((char) character) ? 2 : 3)
			.sum();
	}

	private static RunResult inASandbox(byte[] bytecode, ZoneId timeZone, String inputs, long memoryBytes) {
		// The code can throw the same error as QuickJS without memory, and it can catch that error and go on. So a
		// script is above its memory only when the sandbox got no more memory, and when it also ended with such an
		// error or with a failure of the sandbox.
		AtomicBoolean noMoreMemory = new AtomicBoolean();
		// Only our own code in the sandbox knows these functions. But they must be harmless for the code of the script
		// too, if it finds a way to them: they give only its own inputs and public data, and take only its own end.
		Builtins host = Builtins.builder(ScriptModule.HOST)
			.addVoidToString(ScriptModule.INPUTS, () -> inputs)
			.addStringToString(LocalDateModule.PERIOD, time -> OffsetPeriod.at(time, timeZone))
			.addStringToVoid(ScriptModule.RESULT, json -> {
				throw new ScriptEnd(new RunResult.Ended(
						json.isEmpty() ? new ScriptOutcome.WrongResult() : new ScriptOutcome.Returned(json)));
			})
			.addStringToVoid(ScriptModule.ERROR, error -> {
				throw new ScriptEnd(endWith(error));
			})
			.addStringToVoid(ScriptModule.POSSIBLE_MEMORY_ERROR, error -> {
				throw new ScriptEnd(noMoreMemory.get() ? new RunResult.AboveMemory() : endWith(error));
			})
			.build();
		try (Engine engine = QuickJsSandbox.with(memoryBytes, () -> noMoreMemory.set(true), QuickJsSandbox.output())
			.addBuiltins(host)
			.build()) {
			engine.exec(engine.writeCompiled(LocalDateModule.bytecode()));
			engine.exec(engine.writeCompiled(bytecode));
		}
		catch (ScriptEnd end) {
			return end.result;
		}
		catch (WasmInterruptedException stopped) {
			throw stopped;
		}
		catch (GuestException | WasmEngineException failure) {
			return resultOf(failure, noMoreMemory.get());
		}
		throw new IllegalStateException("The sandbox ended without a result of the script.");
	}

	private static RunResult endWith(String error) {
		return new RunResult.Ended(QuickJsErrorText.outcomeOf(error));
	}

	private static RunResult resultOf(RuntimeException failure, boolean noMoreMemory) {
		// First, because such a sandbox can also fail with an address below zero: the library does not see that the
		// inputs got no memory, and it writes them over the data of QuickJS.
		if (noMoreMemory) {
			return new RunResult.AboveMemory();
		}
		if (failure instanceof WasmEngineException ofTheSandbox && QuickJsSandbox.isTooDeep(ofTheSandbox)) {
			return TOO_MANY_CALLS;
		}
		throw failure;
	}

	/** Ends the sandbox at the end of the script, so that no work of a Promise runs after it. */
	private static final class ScriptEnd extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final transient RunResult result;

		ScriptEnd(RunResult result) {
			super(null, null, false, false);
			this.result = result;
		}

	}

}
