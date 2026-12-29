package io.opencelium.execution.ocel;

import java.util.function.IntFunction;

import io.opencelium.execution.ocel.PartValue.Present;
import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

/**
 * The arguments of 1 call of a function. Each read calculates the argument. So a rule that examines an argument
 * completely before it reads the next one gives the first error, and the run gets no question of an argument after it.
 * <p>
 * The object also keeps the secret mark: a rule that reads a value with the mark gives a result with the mark. So no rule
 * can forget it.
 */
final class FunctionArguments {

	private final String function;

	private final int position;

	private final int size;

	private final IntFunction<Present> calculation;

	private boolean secret;

	FunctionArguments(String function, int position, int size, IntFunction<Present> calculation) {
		this.function = function;
		this.position = position;
		this.size = size;
		this.calculation = calculation;
	}

	/** Calculates an argument for a rule that uses its content. A rule reads each argument 1 time. */
	Object valueAt(int index) {
		return calculation.apply(index).valueWithoutSecret(placeOf(index));
	}

	/**
	 * Calculates an argument for a rule that copies the full value into its result. Only such a rule accepts a value with
	 * the secret mark, and it must give a result for each content of a text. An error for some contents would show a part of
	 * the secret.
	 */
	Object valueToCopyAt(int index) {
		Present argument = calculation.apply(index);
		secret |= argument.secret();
		return argument.value();
	}

	FunctionArgument placeOf(int index) {
		return size == 1 ? new FunctionArgument(function, position)
				: new FunctionArgument(function, index + 1, position);
	}

	int size() {
		return size;
	}

	int position() {
		return position;
	}

	boolean haveSecret() {
		return secret;
	}

}
