package io.opencelium.execution.testsupport.fake;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptPreparation;

/**
 * A script engine of a run that reads no JavaScript: a test gives the result of each code. It records each call. Only the
 * thread of the test uses it.
 */
public final class FakeRunScriptEngine implements RunScriptEngine {

	private final Function<String, ScriptPreparation> resultOf;

	private final List<Preparation> preparations = new ArrayList<>();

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

	@Override
	public ScriptPreparation prepare(String code, List<InputName> inputs, ScriptLimits limits) {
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
