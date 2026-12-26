package io.opencelium.execution.script.quickjs;

import java.util.Optional;
import java.util.function.LongFunction;

import io.opencelium.execution.script.ScriptOutcome;
import io.roastedroot.quickjs4j.core.Builtins;
import io.roastedroot.quickjs4j.core.Engine;
import io.roastedroot.quickjs4j.core.GuestException;
import run.endive.runtime.TrapException;
import run.endive.runtime.WasmRuntimeException;
import run.endive.wasm.WasmEngineException;

/**
 * Runs a compiled script 1 time in a new sandbox on the current thread. An interrupt of the thread stops it before its end:
 * during the write of the inputs without a start, and later with an exception of the sandbox.
 * <p>
 * The sandbox has 2 host functions: one gives the inputs of this script, and the other one gets its result. Only our own
 * code in the sandbox knows them. Code that finds a way to them can read only its own inputs and give only its own result.
 */
final class QuickJsRun {

	/**
	 * The most copies of the text of the inputs at the same time: 1 in the JVM, and 3 in the sandbox before the start of the
	 * code, as UTF-8, as a text of JavaScript and as the values of the inputs. The JVM needs no more for 2 copies during the
	 * write of the text, also when each character has 2 bytes.
	 */
	private static final int COPIES_OF_THE_INPUTS = 4;

	private QuickJsRun() {
	}

	/**
	 * Asks for the inputs, and then runs the script. The text of the inputs stays in the memory of the process until the end
	 * of the script. So it is a part of the memory of the script, and the sandbox gets the rest.
	 *
	 * @param bytecode    the script, as {@link QuickJsCompiler} gives it
	 * @param inputs      gives the JSON object with the value of each input, or nothing when the text would have more
	 *                    characters than the number that it gets
	 * @param memoryBytes the memory of the script
	 * @return the result as the sandbox gives it, or {@link ScriptOutcome.Failed}, also for too little memory
	 */
	static ScriptOutcome of(byte[] bytecode, LongFunction<Optional<String>> inputs, long memoryBytes) {
		return inputs.apply(memoryBytes / COPIES_OF_THE_INPUTS)
			.filter(text -> bytesDuringTheChangeIntoUtf8(text) <= memoryBytes)
			.map(text -> inASandbox(bytecode, text, memoryBytes - bytesOf(text)))
			.orElseGet(ScriptOutcome.Failed::new);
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

	private static ScriptOutcome inASandbox(byte[] bytecode, String inputs, long memoryBytes) {
		Builtins host = Builtins.builder(ScriptModule.HOST)
			.addVoidToString(ScriptModule.INPUTS, () -> inputs)
			.addStringToVoid(ScriptModule.RESULT, result -> {
				throw new ScriptEnd(result);
			})
			.build();
		try (Engine engine = QuickJsSandbox.with(memoryBytes, QuickJsSandbox.output()).addBuiltins(host).build()) {
			engine.exec(engine.writeCompiled(bytecode));
		}
		catch (ScriptEnd end) {
			return end.result.isEmpty() ? new ScriptOutcome.Failed() : new ScriptOutcome.Returned(end.result);
		}
		catch (GuestException | TrapException | WasmRuntimeException _) {
			// A trap of the sandbox, which had no memory for the inputs, for the script or for its result. The library does
			// not see that the inputs have no memory, and it writes them to the address 0. This goes past the end of the
			// sandbox, or over the data of QuickJS. QuickJS then reads an address from this text at its next step. A JSON
			// text has no byte below 0x20, so this address is at 514 MB or more, and no sandbox is so large before the start
			// of the code. The message can hold a text of the script.
			return new ScriptOutcome.Failed();
		}
		catch (WasmEngineException ex) {
			if (QuickJsSandbox.isTooDeep(ex)) {
				return new ScriptOutcome.Failed();
			}
			throw ex;
		}
		throw new IllegalStateException("The sandbox ended without a result of the script.");
	}

	/** Ends the sandbox at the result of the script, so that no work of a Promise runs after it. */
	private static final class ScriptEnd extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final String result;

		/** @param result the JSON text of the result; empty when the script gave no value */
		ScriptEnd(String result) {
			super(null, null, false, false);
			this.result = result;
		}

	}

}
