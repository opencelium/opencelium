package io.opencelium.execution.testsupport.fake;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongFunction;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;
import io.opencelium.execution.testsupport.fixture.StopPoint;

/**
 * A script engine of a run that reads no JavaScript: a test gives the result of the preparation of each code, or the
 * outcome of each run. It records each call. The branches of a run can use it at the same time, and a function of the test
 * then gives the outcomes on their threads. So the function can hold a script open.
 * <p>
 * A test can also hold a script with {@link #holdBeforeTheStart} and {@link #holdOpen}. As in each script engine, an
 * interrupt of the caller ends this hold with a {@link CancellationException}.
 */
public final class FakeRunScriptEngine implements RunScriptEngine {

	/** The outcome of a script whose inputs have more characters than this script engine accepts. */
	public static final ScriptOutcome TOO_LARGE_INPUTS = new ScriptOutcome.AboveLimit(ScriptOutcome.Limit.MEMORY, 128);

	private static final long SMALL_SIZE = 1000;

	private final Function<String, ScriptPreparation> resultOf;

	private final Function<String, ScriptOutcome> outcomeOf;

	private long mostCharacters = 1_000_000;

	private final List<Preparation> preparations = new CopyOnWriteArrayList<>();

	private final List<Duration> waits = new CopyOnWriteArrayList<>();

	private final List<Run> runs = new CopyOnWriteArrayList<>();

	/** The point of each script that waits for its start, by its code. */
	private final Map<String, StopPoint> beforeTheStart = new ConcurrentHashMap<>();

	/** The point of each script that stays open, by its code. */
	private final Map<String, StopPoint> open = new ConcurrentHashMap<>();

	private FakeRunScriptEngine(Function<String, ScriptPreparation> resultOf, Function<String, ScriptOutcome> outcomeOf) {
		this.resultOf = resultOf;
		this.outcomeOf = outcomeOf;
	}

	/** Each code gets the same result. */
	public static FakeRunScriptEngine thatGives(ScriptPreparation result) {
		return thatGives(_ -> result);
	}

	/** Each code gets the result of the function, and each run of a script gives the JSON value {@code null}. */
	public static FakeRunScriptEngine thatGives(Function<String, ScriptPreparation> resultOf) {
		return new FakeRunScriptEngine(resultOf, _ -> new ScriptOutcome.Returned("null"));
	}

	/** Each code is correct, and each run of a script has the same outcome. */
	public static FakeRunScriptEngine thatRuns(ScriptOutcome outcome) {
		return thatRuns(outcome, SMALL_SIZE);
	}

	/**
	 * Each code is correct, and each run of a script returns the same value.
	 *
	 * @param json the value as JSON
	 */
	public static FakeRunScriptEngine returning(String json) {
		return thatRuns(new ScriptOutcome.Returned(json));
	}

	/** @param sizeInBytes the size of each prepared script */
	public static FakeRunScriptEngine thatRuns(ScriptOutcome outcome, long sizeInBytes) {
		return new FakeRunScriptEngine(code -> prepared(code, sizeInBytes), _ -> outcome);
	}

	/** Each code is correct, and each run of a script has the outcome that the function gives for its code. */
	public static FakeRunScriptEngine thatRuns(Function<String, ScriptOutcome> outcomeOf) {
		return new FakeRunScriptEngine(code -> prepared(code, SMALL_SIZE), outcomeOf);
	}

	/** @param characters the most characters that this script engine accepts for the inputs of a script */
	public FakeRunScriptEngine withTheMostCharacters(long characters) {
		mostCharacters = characters;
		return this;
	}

	/**
	 * Lets each run of the code wait before its start, as when other scripts have the memory or the threads of the script
	 * engine. The run of the script is in {@link #runs()} only after this wait.
	 *
	 * @return the point where the script waits until the test lets it go on
	 */
	public StopPoint holdBeforeTheStart(String code) {
		return beforeTheStart.computeIfAbsent(code, _ -> new StopPoint());
	}

	/**
	 * Holds each run of the code open after its start.
	 *
	 * @return the point where the script stays until the test lets it go on to its outcome
	 */
	public StopPoint holdOpen(String code) {
		return open.computeIfAbsent(code, _ -> new StopPoint());
	}

	/** @return the result of the preparation of a correct code */
	public static ScriptPreparation prepared(String code) {
		return prepared(code, SMALL_SIZE);
	}

	/** @return the result of the preparation of a correct code whose prepared script has this size */
	public static ScriptPreparation prepared(String code, long sizeInBytes) {
		return new ScriptPreparation.Prepared(new Script(code, sizeInBytes));
	}

	/** @return each preparation, in the order of the calls */
	public List<Preparation> preparations() {
		return List.copyOf(preparations);
	}

	/** @return the time that the caller could wait in each preparation, in the order of the calls */
	public List<Duration> waits() {
		return List.copyOf(waits);
	}

	/** @return each run of a script that started, in the order of the starts */
	public List<Run> runs() {
		return List.copyOf(runs);
	}

	@Override
	public ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait) {
		waits.add(wait.remaining());
		preparations.add(new Preparation(code, inputs.stream().map(InputName::text).toList(), limits));
		return resultOf.apply(code);
	}

	/** Reads no date, so the time zone has no effect on the outcome. */
	@Override
	public ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs) {
		return run(script, timeZone, inputs, () -> false);
	}

	/** Reads the stop after the wait of the script, directly before its start. */
	@Override
	public ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs,
			BooleanSupplier stopped) {
		String code = ((Script) script).code();
		stayAt(beforeTheStart.get(code));
		if (stopped.getAsBoolean()) {
			throw new CancellationException("The run stopped before the start of the script.");
		}
		Optional<String> text = inputs.apply(mostCharacters);
		if (text.isEmpty()) {
			return TOO_LARGE_INPUTS;
		}
		runs.add(new Run(code, text.get()));
		stayAt(open.get(code));
		return outcomeOf.apply(code);
	}

	/** @param held {@code null} for a script that the test does not hold here */
	private static void stayAt(StopPoint held) {
		if (held == null) {
			return;
		}
		try {
			held.runUntilAnInterrupt();
		}
		catch (InterruptedException _) {
			Thread.currentThread().interrupt();
			throw new CancellationException("The caller of the script was interrupted.");
		}
	}

	/**
	 * 1 preparation.
	 *
	 * @param code   the code of the script
	 * @param inputs the names of its inputs, in the order of the call
	 */
	public record Preparation(String code, List<String> inputs, ScriptLimits limits) {

	}

	/**
	 * 1 run of a script.
	 *
	 * @param code   the code of the script
	 * @param inputs the JSON text with the values of its inputs
	 */
	public record Run(String code, String inputs) {

	}

	/** A script that this script engine prepared. */
	private record Script(String code, long sizeInBytes) implements PreparedScript {

	}

}
