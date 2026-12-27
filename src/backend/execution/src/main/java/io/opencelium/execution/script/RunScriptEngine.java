package io.opencelium.execution.script;

import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;

/**
 * The script engine for the scripts of a run. It accepts the same JavaScript as the {@link ScriptEngine} that examines a
 * code at a save.
 * <p>
 * The code can hold data of an OpenCelium user, so an implementation shows no part of it in a result, in an exception or in
 * a log line.
 */
public interface RunScriptEngine {

	/**
	 * Examines and compiles a code before the first request of its run, and runs nothing. The code is the body of 1 function
	 * in the strict mode of JavaScript, and each input is a parameter of this function.
	 * <p>
	 * The caller waits until the script engine has the memory for the script and a free thread. This wait does not count as
	 * the time of the script.
	 *
	 * @param code   the code as the workflow holds it
	 * @param inputs the names of the inputs of the script, each 1 time
	 * @param limits the limits of the run for each script
	 * @param wait   the time that the caller can still wait for the memory and for a free thread; the method takes only its
	 *               waits from it, and not the time of the script
	 * @return the prepared script, the error of the code, or the end of the wait
	 * @throws CancellationException as {@link ScriptEngine#check} throws it
	 * @throws IllegalStateException as {@link ScriptEngine#check} throws it
	 */
	ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait);

	/**
	 * Runs a prepared script 1 time, with the limits of its preparation. It finds nothing of an earlier run, and the script
	 * ends at its {@code return}. {@code Date} in the code follows the JavaScript standard with the time zone of the workflow
	 * as its local time zone, also for the summer time.
	 * <p>
	 * The caller waits until the script engine has the memory for the script and a free thread. This wait does not count as
	 * the time of the script.
	 *
	 * @param script   a script that this script engine prepared
	 * @param timeZone the time zone from the applied settings of the workflow: a time zone with a name, or only an offset
	 * @param inputs   gives a JSON object with the value of each input by its name. The text is a part of the memory of the
	 *                 script, so the script engine asks for it 1 time when the script has its memory, possibly on another
	 *                 thread. It gives the most characters that the text can have. Nothing comes back for a longer text, and
	 *                 the script is then above its memory limit without a start of the code.
	 * @return the value that the code returns, as {@code JSON.stringify} writes it, or why the script gave none. The code can
	 *         change the objects of JavaScript that write this text and its own error, so the text is possibly no JSON, the
	 *         error name possibly no name of JavaScript, and the line possibly outside the code.
	 * @throws CancellationException as {@link ScriptEngine#check} throws it
	 * @throws IllegalStateException as {@link ScriptEngine#check} throws it
	 */
	ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs);

	/**
	 * Runs a prepared script 1 time, as {@link #run(PreparedScript, ZoneId, LongFunction)} does, but only when its workflow
	 * run is not stopped. The script engine reads the stop after the waits for the memory and for a free thread, directly
	 * before the start of the script. A script that started comes to its end, also when the workflow run stops during it.
	 *
	 * @param stopped gives {@code true} when no script of the workflow run must start any more. The script engine possibly
	 *                asks it on another thread.
	 * @throws CancellationException also when the workflow run stopped before the start of the script. The thread of the
	 *                               caller then has no interrupt flag.
	 */
	ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs,
			BooleanSupplier stopped);

}
