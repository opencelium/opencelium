package io.opencelium.execution.script;

import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.script.ScriptOutcome.Limit;

/**
 * Prepares and runs the scripts of 1 run with the script engine. It keeps 5 MB of prepared scripts or less, and it prepares
 * each other script again before each use. All branches of the run use it at the same time. After the stop of the run, it
 * starts no script, and an open script comes to its end.
 */
public final class ScriptRunner {

	/** A small code can need some hundred times its size, so a run does not keep each prepared script. */
	private static final long MAX_KEPT_BYTES = 5L * 1024 * 1024;

	private static final String ANY_ERROR = "Error";

	/** The error names of the JavaScript standard. */
	private static final Set<String> STANDARD_ERRORS = Set.of(ANY_ERROR, "AggregateError", "EvalError", "RangeError",
			"ReferenceError", "SyntaxError", "TypeError", "URIError");

	private final RunScriptEngine engine;

	private final ScriptLimits limits;

	private final ZoneId timeZone;

	private final RunStop stop;

	/** Only {@link #prepare} changes it, and the run calls that method before its branches start. */
	private final Map<ScriptKey, PreparedScript> kept = new HashMap<>();

	private long keptBytes;

	/** A script that the run does not keep can be large, so only 1 branch at a time has one. */
	private final Lock scriptThatIsNotKept = new ReentrantLock();

	/**
	 * @param engine   the script engine of the installation
	 * @param limits   the limits of the run for each script
	 * @param timeZone the local time zone of the dates in each script
	 * @param stop     the stop of the run
	 */
	public ScriptRunner(RunScriptEngine engine, ScriptLimits limits, ZoneId timeZone, RunStop stop) {
		this.engine = engine;
		this.limits = limits;
		this.timeZone = timeZone;
		this.stop = stop;
	}

	/**
	 * Examines and compiles a code before the first request of the run, and runs nothing. Only the thread of the run calls
	 * this method, and only before the first call of {@link #run}.
	 *
	 * @param code   the code as the workflow holds it
	 * @param inputs the names of the inputs of the script, each 1 time
	 * @param wait   the time that the caller can still wait for the script engine
	 * @return the result of the script engine
	 */
	public ScriptPreparation prepare(String code, List<InputName> inputs, WaitBudget wait) {
		ScriptPreparation result = engine.prepare(code, inputs, limits, wait);
		if (result instanceof ScriptPreparation.Prepared(PreparedScript script)) {
			keep(ScriptKey.of(code, inputs), script);
		}
		return result;
	}

	/** 2 script nodes with the same code and the same input names have 1 prepared script. */
	private void keep(ScriptKey key, PreparedScript script) {
		long bytes = script.sizeInBytes();
		if (bytes <= MAX_KEPT_BYTES - keptBytes && kept.putIfAbsent(key, script) == null) {
			keptBytes += bytes;
		}
	}

	/**
	 * Runs a script 1 time and waits for its end. The code gets a number that JavaScript cannot hold as a text with each
	 * digit and without an exponent, at each depth of an input.
	 * <p>
	 * The caller waits until the script engine has the memory for the script and a free thread, without a limit of this wait.
	 * This also applies to the second preparation of a script that the run does not keep. During the wait, only the values
	 * of the inputs need memory: the script engine asks for their text when the script has its memory.
	 * <p>
	 * The stop of the run does not interrupt this call. A script that waits at the stop ends at its turn without a start, and
	 * an open script gives its outcome also after the stop.
	 *
	 * @param code   the code as the workflow holds it
	 * @param inputs the value of each input by its name: a {@link Map}, a {@link List}, a {@link String}, a {@link Number}
	 *               with 1,000 digits or less, a {@link Boolean} or {@code null}
	 * @return the value of the script as a correct JSON text, or why it gave none. A script is above its memory limit also
	 *         for inputs whose text is too long for this memory, and for inputs with more levels than a value of a run can
	 *         have. The error name of a failed script is a standard name of JavaScript, and its line is in the code.
	 * @throws CancellationException when the run stopped before the start of the script. Also when something else than the stop
	 *                               interrupts the thread, and when the script engine closes before the end of the script.
	 * @throws IllegalStateException when the script engine refuses a code that it prepared before
	 */
	public ScriptOutcome run(String code, Map<String, ?> inputs) {
		return stop.withoutInterrupt(() -> outcomeOf(code, inputs));
	}

	/** Looks at the stop before each wait, so that a stopped run does not wait for the script engine again. */
	private ScriptOutcome outcomeOf(String code, Map<String, ?> inputs) {
		refuseAfterTheStop();
		List<InputName> names = inputs.keySet().stream().map(InputName::new).toList();
		PreparedScript script = kept.get(ScriptKey.of(code, names));
		if (script != null) {
			return outcomeOf(script, code, inputs);
		}
		scriptThatIsNotKept.lock();
		try {
			// Without this look, each waiting branch of a stopped run would still hold the script engine for a preparation.
			refuseAfterTheStop();
			ScriptPreparation preparation = engine.prepare(code, names, limits, WaitBudget.withoutALimit());
			refuseAfterTheStop();
			return switch (preparation) {
				case ScriptPreparation.Prepared(PreparedScript prepared) -> outcomeOf(prepared, code, inputs);
				// The first preparation of the code had the same memory, so only the time can be the reason.
				case ScriptPreparation.AboveLimit _ ->
					new ScriptOutcome.AboveLimit(Limit.TIME, limits.maxScriptSeconds());
				case ScriptPreparation.Incorrect _, ScriptPreparation.NoFreeThread _ ->
					throw new IllegalStateException("The script engine refused a script that it prepared before.");
			};
		}
		finally {
			scriptThatIsNotKept.unlock();
		}
	}

	/**
	 * Refuses a script that the run would start next. A caller with other work before {@link #run}, for example the values of
	 * the inputs, asks first, because the stop then prevents the script and not only this work.
	 *
	 * @throws CancellationException when the run stopped
	 */
	public void refuseAfterTheStop() {
		if (stop.preventsTheNextScript()) {
			throw new CancellationException("The run stopped before the start of the script.");
		}
	}

	/**
	 * The code can change the objects of JavaScript that write its result, and it can change its own error. So each value of
	 * the script engine is examined.
	 */
	private ScriptOutcome outcomeOf(PreparedScript script, String code, Map<String, ?> inputs) {
		return switch (engine.run(script, timeZone, mostCharacters -> InputsText.of(inputs, mostCharacters),
				stop::preventsTheNextScript)) {
			case ScriptOutcome.Returned(String json) when !RunJson.isValue(json) -> new ScriptOutcome.WrongResult();
			case ScriptOutcome.Failed(String error, Integer line) ->
				new ScriptOutcome.Failed(standardNameOf(error), isIn(code, line) ? line : null);
			case ScriptOutcome.Returned value -> value;
			case ScriptOutcome.WrongResult wrong -> wrong;
			case ScriptOutcome.AboveLimit limit -> limit;
		};
	}

	/** Each other name can hold a value of the run, and each reader of the run record sees the name. */
	private static String standardNameOf(String error) {
		return error != null && STANDARD_ERRORS.contains(error) ? error : ANY_ERROR;
	}

	private static boolean isIn(String code, Integer line) {
		return line != null && line >= 1 && line <= CodeLines.in(code);
	}

	/**
	 * What makes 2 scripts the same: the code and the names of the inputs in their order. An OpenCelium user can write many
	 * codes with 1 hash code, and the order of the keys then keeps the map fast.
	 *
	 * @param inputs the names with a comma between them, which no name has
	 */
	private record ScriptKey(String code, String inputs) implements Comparable<ScriptKey> {

		private static final Comparator<ScriptKey> ORDER = Comparator.comparing(ScriptKey::code)
			.thenComparing(ScriptKey::inputs);

		static ScriptKey of(String code, List<InputName> inputs) {
			return new ScriptKey(code, inputs.stream().map(InputName::text).collect(Collectors.joining(",")));
		}

		@Override
		public int compareTo(ScriptKey other) {
			return ORDER.compare(this, other);
		}

		/** Without the code, because it can hold data of an OpenCelium user. */
		@Override
		public String toString() {
			return "ScriptKey[]";
		}

	}

}
