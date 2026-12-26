package io.opencelium.core.testsupport.fake;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;

/**
 * A script engine that reads no JavaScript: a test gives the result of each code. It records each code that it examines, in
 * the order of the checks. Its waits need no time: they only take their time from the budget. A check whose wait is longer
 * than the rest of the budget gets no thread, as in the real script engine. More than 1 thread can use it.
 */
public final class FakeScriptEngine implements ScriptEngine {

	private final Function<String, ScriptCheck> resultOf;

	private final Duration waitOfEachCheck;

	private final List<Examined> examined = Collections.synchronizedList(new ArrayList<>());

	private FakeScriptEngine(Function<String, ScriptCheck> resultOf, Duration waitOfEachCheck) {
		this.resultOf = resultOf;
		this.waitOfEachCheck = waitOfEachCheck;
	}

	/** Each code gets the same result, and no check waits for a thread. */
	public static FakeScriptEngine thatGives(ScriptCheck result) {
		return thatGives(_ -> result);
	}

	/** Each code gets the result of the function, and no check waits for a thread. */
	public static FakeScriptEngine thatGives(Function<String, ScriptCheck> resultOf) {
		return new FakeScriptEngine(resultOf, Duration.ZERO);
	}

	/** Each code is correct, after the wait for a thread. */
	public static FakeScriptEngine thatWaitsBeforeEachCheck(Duration wait) {
		return new FakeScriptEngine(_ -> new ScriptCheck.Correct(), wait);
	}

	/** @return each code that this script engine examined, in the order of the checks */
	public List<Examined> examined() {
		return List.copyOf(examined);
	}

	/** @return only the text of each code of {@link #examined()} */
	public List<String> examinedCodes() {
		return examined().stream().map(Examined::code).toList();
	}

	@Override
	public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
		Duration longestWait = wait.remaining();
		if (waitOfEachCheck.compareTo(longestWait) > 0) {
			wait.take(longestWait);
			return new ScriptCheck.NoFreeThread();
		}
		wait.take(waitOfEachCheck);
		examined.add(new Examined(code, inputs.stream().map(InputName::text).toList(), longestWait));
		return resultOf.apply(code);
	}

	/**
	 * 1 check.
	 *
	 * @param code        the code of the script
	 * @param inputs      the names of its inputs, in the order of the call
	 * @param longestWait the time that the caller could wait for a thread before this check
	 */
	public record Examined(String code, List<String> inputs, Duration longestWait) {

	}

}
