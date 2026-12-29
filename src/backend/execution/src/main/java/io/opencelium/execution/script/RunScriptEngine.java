package io.opencelium.execution.script;

import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;

/**
 * The script engine for the scripts of a run. It accepts the same JavaScript as the {@link ScriptEngine} that examines a
 * code at a save.
 * <p>
 * The code can hold data of an OpenCelium user, so an implementation shows no part of it in a result, in an exception or in
 * a log line. An interrupt of the caller and a close of the script engine end each method as they end
 * {@link ScriptEngine#check}.
 */
public interface RunScriptEngine {

	/**
	 * Examines and compiles a code before the first request of its run, and runs nothing. The code is the body of 1 function
	 * in the strict mode of JavaScript, and each input is a parameter of this function.
	 * <p>
	 * The caller waits until the script engine has the memory for the script and a free thread. This wait does not count as
	 * the time of the script.
	 */
	ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait);

	/**
	 * Runs a prepared script 1 time, with the limits of its preparation. It finds nothing of an earlier run, and the script
	 * ends at its {@code return}. {@code Date} in the code follows the JavaScript standard with the time zone of the workflow
	 * as its local time zone, also for the summer time.
	 * <p>
	 * The caller waits until the script engine has the memory for the script and a free thread. This wait does not count as
	 * the time of the script.
	 * <p>
	 * No script of a stopped workflow run starts: this method then throws a
	 * {@link java.util.concurrent.CancellationException}, and the thread of the caller has no interrupt flag. The
	 * script engine reads the stop after the waits and after the question for the inputs, directly before the start of
	 * the code. So a script that waits at the stop ends only at its turn. A script that started comes to its end, also
	 * when the workflow run stops during it.
	 *
	 * @param inputs   gives a JSON object with the value of each input by its name. The text is a part of the memory of the
	 *                 script, so the script engine asks for it 1 time when the script has its memory, possibly on another
	 *                 thread. It gives the most characters that the text can have. Nothing comes back for a longer text, and
	 *                 the script is then above its memory limit without a start of the code.
	 * @param stopped  gives {@code true} when no script of the workflow run must start any more. The script engine
	 *                 possibly asks it on another thread.
	 * @return the value that the code returns, as {@code JSON.stringify} writes it, or why the script gave none. The code can
	 *         change the objects of JavaScript that write this text and its own error, so the text is possibly no JSON, the
	 *         error name possibly no name of JavaScript, and the line possibly outside the code.
	 */
	ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs,
			BooleanSupplier stopped);

}
