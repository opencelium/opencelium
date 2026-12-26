package io.opencelium.execution.script;

import java.util.List;
import java.util.concurrent.CancellationException;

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
	 * ends at its {@code return}.
	 * <p>
	 * The caller waits until the script engine has the memory for the script and a free thread. This wait does not count as
	 * the time of the script.
	 *
	 * @param script a script that this script engine prepared
	 * @param inputs a JSON object with the value of each input by its name
	 * @return the value that the code returns, as {@code JSON.stringify} writes it, or the failure. The code can change the
	 *         objects of JavaScript that write this text, so the text is possibly no JSON.
	 * @throws CancellationException as {@link ScriptEngine#check} throws it
	 * @throws IllegalStateException as {@link ScriptEngine#check} throws it
	 */
	ScriptOutcome run(PreparedScript script, String inputs);

}
