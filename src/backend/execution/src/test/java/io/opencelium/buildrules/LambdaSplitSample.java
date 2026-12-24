package io.opencelium.buildrules;

import java.util.function.BiFunction;

/** Breaks the rule for the regular expressions of the JDK: the function of an enum constant does a split. */
enum LambdaSplitSample {

	SPLIT((text, separator) -> text.split(separator));

	private final BiFunction<String, String, String[]> function;

	LambdaSplitSample(BiFunction<String, String, String[]> function) {
		this.function = function;
	}

	String[] apply(String text, String separator) {
		return function.apply(text, separator);
	}

}
