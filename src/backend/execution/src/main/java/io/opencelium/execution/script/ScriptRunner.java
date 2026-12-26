package io.opencelium.execution.script;

import java.util.List;
import java.util.Map;

/**
 * Prepares and runs the scripts of 1 run with the script engine. It keeps 5 MB of prepared scripts or less, and it prepares
 * each other script again before each use. All branches of the run use it at the same time.
 */
public final class ScriptRunner {

	private final RunScriptEngine engine;

	private final ScriptLimits limits;

	/**
	 * @param engine the script engine of the installation
	 * @param limits the limits of the run for each script
	 */
	public ScriptRunner(RunScriptEngine engine, ScriptLimits limits) {
		this.engine = engine;
		this.limits = limits;
	}

	/**
	 * Examines and compiles a code before the first request of the run, and runs nothing.
	 *
	 * @param code   the code as the workflow holds it
	 * @param inputs the names of the inputs of the script, each 1 time
	 * @param wait   the time that the caller can still wait for the script engine
	 * @return the result of the script engine
	 */
	public ScriptPreparation prepare(String code, List<InputName> inputs, WaitBudget wait) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Runs a script 1 time and waits for its end. The code gets a number that JavaScript cannot hold as a text with each
	 * digit and without an exponent, at each depth of an input.
	 * <p>
	 * The caller waits until the script engine has the memory for the script and a free thread, without a limit of this wait.
	 * This also applies to the second preparation of a script that the run does not keep.
	 *
	 * @param code   the code as the workflow holds it
	 * @param inputs the value of each input by its name: a {@link Map}, a {@link List}, a {@link String}, a {@link Number}
	 *               with 1,000 digits or less, a {@link Boolean} or {@code null}
	 * @return the value of the script as a correct JSON text, or the failure
	 */
	public ScriptOutcome run(String code, Map<String, ?> inputs) {
		throw new UnsupportedOperationException();
	}

}
