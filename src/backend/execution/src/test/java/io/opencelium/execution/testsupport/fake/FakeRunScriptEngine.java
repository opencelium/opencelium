package io.opencelium.execution.testsupport.fake;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptPreparation;
import io.opencelium.execution.script.WaitBudget;

/**
 * A script engine of a run that reads no JavaScript: a test gives the result of each code. It records each call. Only the
 * thread of the test uses it.
 */
public final class FakeRunScriptEngine implements RunScriptEngine {

	private final Function<String, ScriptPreparation> resultOf;

	private final List<Preparation> preparations = new ArrayList<>();

	private final List<Duration> waits = new ArrayList<>();

	private FakeRunScriptEngine(Function<String, ScriptPreparation> resultOf) {
		this.resultOf = resultOf;
	}

	/** Each code gets the same result. */
	public static FakeRunScriptEngine thatGives(ScriptPreparation result) {
		return thatGives(_ -> result);
	}

	/** Each code gets the result of the function. */
	public static FakeRunScriptEngine thatGives(Function<String, ScriptPreparation> resultOf) {
		return new FakeRunScriptEngine(resultOf);
	}

	/** @return each call, in the order of the calls */
	public List<Preparation> preparations() {
		return List.copyOf(preparations);
	}

	/** @return the time that the caller could wait in each call, in the order of the calls */
	public List<Duration> waits() {
		return List.copyOf(waits);
	}

	@Override
	public ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits, WaitBudget wait) {
		waits.add(wait.remaining());
		preparations.add(new Preparation(code, inputs.stream().map(InputName::text).toList(), limits));
		return resultOf.apply(code);
	}

	/**
	 * 1 call.
	 *
	 * @param code   the code of the script
	 * @param inputs the names of its inputs, in the order of the call
	 */
	public record Preparation(String code, List<String> inputs, ScriptLimits limits) {

	}

}
