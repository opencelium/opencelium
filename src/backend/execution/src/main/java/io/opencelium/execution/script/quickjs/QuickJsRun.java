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

/**
 * Runs a compiled script 1 time in a new sandbox on the current thread. An interrupt of the thread stops it before its end
 * with an exception, also during the write of the inputs.
 * <p>
 * The sandbox has 5 host functions: one gives the inputs of this script, one gives the offsets of its time zone, and each
 * other one gets an end of it, its result or its error. Only our own code in the sandbox knows them. Code that finds a way
 * to them can read only its own inputs and the public data of its time zone, and give only its own end.
 * <p>
 * The code can throw the same error as QuickJS without memory, and it can also catch that error and go on. So a script is
 * above its memory only when 2 things are true: the sandbox did not get more memory, and the script ended with such an error
 * or with a failure of the sandbox itself.
 */
final class QuickJsRun {

	/**
	 * The most copies of the text of the inputs at the same time: 1 in the JVM, and 3 in the sandbox before the start of the
	 * code, as UTF-8, as a text of JavaScript and as the values of the inputs. The JVM needs no more for 2 copies during the
	 * write of the text, also when each character has 2 bytes.
	 */
	private static final int COPIES_OF_THE_INPUTS = 4;

	/**
	 * The end of code with too many calls in each other. The sandbox itself ends then, so JavaScript gives no error. The
	 * name is the one that JavaScript has for this error.
	 */
	private static final RunResult TOO_MANY_CALLS = new RunResult.Ended(new ScriptOutcome.Failed("RangeError", null));

	private QuickJsRun() {
	}

	/**
	 * Asks for the inputs, and then runs the script when its workflow run is not stopped. The text of the inputs stays in the
	 * memory of the process until the end of the script. So it is a part of the memory of the script, and the sandbox gets the
	 * rest.
	 *
	 * @param bytecode    the script, as {@link QuickJsCompiler} gives it
	 * @param timeZone    the local time zone of {@code Date}
	 * @param inputs      gives the JSON object with the value of each input, or nothing when the text would have more
	 *                    characters than the number that it gets
	 * @param stopped     gives {@code true} when the workflow run is stopped, so that the script must not start
	 * @param memoryBytes the memory of the script
	 * @return the result or the error as the sandbox gives it, that the memory is not sufficient, or that the script did not
	 *         start
	 * @throws CancellationException when the thread is interrupted before the start of the sandbox
	 */
	static RunResult of(byte[] bytecode, ZoneId timeZone, LongFunction<Optional<String>> inputs, BooleanSupplier stopped,
			long memoryBytes) {
		Optional<String> written = inputs.apply(memoryBytes / COPIES_OF_THE_INPUTS);
		if (Thread.currentThread().isInterrupted()) {
			// The text is then possibly missing for this reason, and not because it is too long.
			throw new CancellationException();
		}
		// Only now, because the write of large inputs needs time, and the stop can come during it.
		if (stopped.getAsBoolean()) {
			return new RunResult.Stopped();
		}
		return written.filter(text -> bytesDuringTheChangeIntoUtf8(text) <= memoryBytes)
			.map(text -> inASandbox(bytecode, timeZone, text, memoryBytes - bytesOf(text)))
			.orElseGet(RunResult.AboveMemory::new);
	}

	/** The JVM keeps a text with 1 byte for each character, or with 2 when 1 character or more is not in ISO 8859-1. */
	private static long bytesOf(String text) {
		return largestCharacterOf(text) <= 0xFF ? text.length() : 2L * text.length();
	}

	/**
	 * The library gives the text to the sandbox as UTF-8. Java first writes it into a buffer that has space for the longest
	 * form of each character, and then copies the used part. A text with only ASCII needs no buffer.
	 */
	private static long bytesDuringTheChangeIntoUtf8(String text) {
		int largest = largestCharacterOf(text);
		int bufferBytes = largest < 0x80 ? 0 : largest <= 0xFF ? 2 : 3;
		return bytesOf(text) + (long) bufferBytes * text.length() + utf8BytesOf(text);
	}

	private static int largestCharacterOf(String text) {
		return text.chars().max().orElse(0);
	}

	/** Each half of a character above U+FFFF counts as 2 of its 4 bytes. */
	private static long utf8BytesOf(String text) {
		return text.chars()
			.mapToLong(character -> character < 0x80 ? 1 : character < 0x800 || Character.isSurrogate((char) character) ? 2 : 3)
			.sum();
	}

	private static RunResult inASandbox(byte[] bytecode, ZoneId timeZone, String inputs, long memoryBytes) {
		AtomicBoolean noMoreMemory = new AtomicBoolean();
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

	/**
	 * Gives the result of a script whose sandbox failed. A sandbox without memory comes first, because it can fail with an
	 * address below zero, as too many calls do. For example, the library does not see that the inputs have no memory, and it
	 * writes them to the address 0, over the data of QuickJS. QuickJS then reads an address from this text at its next step.
	 *
	 * @param failure      its message can hold a text of the script
	 * @param noMoreMemory {@code true} when the sandbox did not get more memory
	 */
	private static RunResult resultOf(RuntimeException failure, boolean noMoreMemory) {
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
