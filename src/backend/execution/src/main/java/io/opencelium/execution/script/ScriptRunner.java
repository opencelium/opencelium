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

public final class ScriptRunner {

	/** A small code can need some hundred times its size, so a run does not keep each prepared script. */
	private static final long MAX_KEPT_BYTES = 5L * 1024 * 1024;

	private static final String ANY_ERROR = "Error";

	private static final Set<String> STANDARD_ERRORS = Set.of(ANY_ERROR, "AggregateError", "EvalError", "RangeError",
			"ReferenceError", "SyntaxError", "TypeError", "URIError");

	private final RunScriptEngine engine;

	private final ScriptLimits limits;

	private final ZoneId timeZone;

	private final RunStop stop;

	/** Only {@link #prepare} changes it, and the run must call that method before its flow starts. */
	private final Map<ScriptKey, PreparedScript> kept = new HashMap<>();

	private long keptBytes;

	/** A script that the run does not keep can be large, so only 1 branch or round at a time has one. */
	private final Lock scriptThatIsNotKept = new ReentrantLock();

	public ScriptRunner(RunScriptEngine engine, ScriptLimits limits, ZoneId timeZone, RunStop stop) {
		this.engine = engine;
		this.limits = limits;
		this.timeZone = timeZone;
		this.stop = stop;
	}

	public ScriptPreparation prepare(String code, List<InputName> inputs, WaitBudget wait) {
		ScriptPreparation result = engine.prepare(code, inputs, limits, wait);
		if (result instanceof ScriptPreparation.Prepared(PreparedScript script)) {
			keep(ScriptKey.of(code, inputs), script);
		}
		return result;
	}

	private void keep(ScriptKey key, PreparedScript script) {
		long bytes = script.sizeInBytes();
		if (bytes <= MAX_KEPT_BYTES - keptBytes && kept.putIfAbsent(key, script) == null) {
			keptBytes += bytes;
		}
	}

	/** The caller must refuse a number with more than 1,000 digits in an input: its text can need gigabytes. */
	public ScriptOutcome run(String code, Map<String, ?> inputs) {
		return stop.withoutInterrupt(() -> outcomeOf(code, inputs));
	}

	private ScriptOutcome outcomeOf(String code, Map<String, ?> inputs) {
		refuseAfterTheStop();
		List<InputName> names = inputs.keySet().stream().map(InputName::new).toList();
		PreparedScript script = kept.get(ScriptKey.of(code, names));
		if (script != null) {
			return outcomeOf(script, code, inputs);
		}
		scriptThatIsNotKept.lock();
		try {
			// Without this look, each waiting branch or round of a stopped run would still use the script engine for
			// a preparation.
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

	/** Field scripts call it before their inputs: the error of an earlier script of the node would hide the stop. */
	public void refuseAfterTheStop() {
		if (stop.preventsTheNextScript()) {
			throw new CancellationException("The run stopped before the start of the script.");
		}
	}

	/** The code can change the objects of JavaScript that write its result and its error, so both are examined. */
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

	/** A user can write many codes with 1 hash code: only the order of the keys then keeps the map fast. */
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
