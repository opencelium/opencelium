package io.opencelium.execution.ocel;

import java.util.function.IntFunction;

import io.opencelium.execution.ocel.PartValue.Present;
import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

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

	/** Each call calculates the argument again, so a rule must read each argument only 1 time. */
	Object valueAt(int index) {
		return calculation.apply(index).valueWithoutSecret(placeOf(index));
	}

	/** Only for a rule that copies the full value and accepts each text: an error would show a part of a secret. */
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
