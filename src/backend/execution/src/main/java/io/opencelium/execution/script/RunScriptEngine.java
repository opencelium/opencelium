package io.opencelium.execution.script;

import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;

/** Must accept the same JavaScript as the {@link ScriptEngine} of a save, and show no code in an exception or a log. */
public interface RunScriptEngine {

	ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait);

	/**
	 * Must ask for {@code inputs} only when the script has its memory, so that a script that waits holds no text. The
	 * number is the most characters; no result is a longer text. Must ask {@code stopped} 1 time, directly before the
	 * code starts, and for true throw a {@link java.util.concurrent.CancellationException} without an interrupt flag.
	 */
	ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs,
			BooleanSupplier stopped);

}
