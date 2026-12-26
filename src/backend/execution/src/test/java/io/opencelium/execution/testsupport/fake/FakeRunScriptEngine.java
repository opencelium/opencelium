package io.opencelium.execution.testsupport.fake;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongFunction;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.PreparedScript;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

/**
 * A script engine of a run that reads no JavaScript: a test gives the result of the preparation of each code, or the
 * outcome of each run. It records each call. Only the thread of the test uses it.
 */
public final class FakeRunScriptEngine implements RunScriptEngine {

	/** The outcome of a script whose inputs have more characters than this script engine accepts. */
	public static final ScriptOutcome TOO_LARGE_INPUTS = new ScriptOutcome.AboveLimit(ScriptOutcome.Limit.MEMORY, 128);

	private static final long SMALL_SIZE = 1000;

	private final Function<String, ScriptPreparation> resultOf;

	private final ScriptOutcome outcome;

	private long mostCharacters = 1_000_000;

	private final List<Preparation> preparations = new ArrayList<>();

	private final List<Duration> waits = new ArrayList<>();

	private final List<Run> runs = new ArrayList<>();

	private FakeRunScriptEngine(Function<String, ScriptPreparation> resultOf, ScriptOutcome outcome) {
		this.resultOf = resultOf;
		this.outcome = outcome;
	}

	/** Each code gets the same result. */
	public static FakeRunScriptEngine thatGives(ScriptPreparation result) {
		return thatGives(_ -> result);
	}

	/** Each code gets the result of the function, and each run of a script gives the JSON value {@code null}. */
	public static FakeRunScriptEngine thatGives(Function<String, ScriptPreparation> resultOf) {
		return new FakeRunScriptEngine(resultOf, new ScriptOutcome.Returned("null"));
	}

	/** Each code is correct, and each run of a script has the same outcome. */
	public static FakeRunScriptEngine thatRuns(ScriptOutcome outcome) {
		return thatRuns(outcome, SMALL_SIZE);
	}

	/** @param sizeInBytes the size of each prepared script */
	public static FakeRunScriptEngine thatRuns(ScriptOutcome outcome, long sizeInBytes) {
		return new FakeRunScriptEngine(code -> prepared(code, sizeInBytes), outcome);
	}

	/** @param characters the most characters that this script engine accepts for the inputs of a script */
	public FakeRunScriptEngine withTheMostCharacters(long characters) {
		mostCharacters = characters;
		return this;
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

	/** @return each run of a script, in the order of the calls */
	public List<Run> runs() {
		return List.copyOf(runs);
	}

	@Override
	public ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait) {
		waits.add(wait.remaining());
		preparations.add(new Preparation(code, inputs.stream().map(InputName::text).toList(), limits));
		return resultOf.apply(code);
	}

	@Override
	public ScriptOutcome run(PreparedScript script, LongFunction<Optional<String>> inputs) {
		Optional<String> text = inputs.apply(mostCharacters);
		text.ifPresent(json -> runs.add(new Run(((Script) script).code(), json)));
		return text.isPresent() ? outcome : TOO_LARGE_INPUTS;
	}

	/** Reads no date, so the time zone has no effect on the outcome. */
	@Override
	public ScriptOutcome run(PreparedScript script, ZoneId timeZone, LongFunction<Optional<String>> inputs) {
		return run(script, inputs);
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
