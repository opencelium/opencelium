package io.opencelium.execution.ocel;

import io.opencelium.execution.ocel.ReadingPlace.FunctionArgument;

/**
 * Gives the text of a value of a run. A text stays the same. A number gives each of its digits and no exponent, for
 * example {@code 1000} for {@code 1e3}. {@link #of} is for a place that reads a text, and {@link #ofEachType} is for a
 * place that writes a value into a text.
 */
final class ValueText {

	private ValueText() {
	}

	/**
	 * Reads the text for an operator or a function that accepts only a text and a number.
	 *
	 * @param value the JSON value, as {@link ValueAnswer.Value} describes it. An operator has its own result for
	 *              {@code null}, so it does not ask for the text of {@code null}.
	 */
	static String of(Object value, ReadingPlace place) {
		return switch (value) {
			case String text -> text;
			case Number number -> ValueJson.textOfNumber(number, place);
			case null, default ->
				throw FailedCalculationException.wrongType(place, acceptedAt(place), ValueType.of(value));
		};
	}

	private static String acceptedAt(ReadingPlace place) {
		return place instanceof FunctionArgument ? "a text or a number" : "a text, a number or `null`";
	}

	/** Gives the text of a value of each type. A value that is no text gives its JSON text. */
	static String ofEachType(Object value, ReadingPlace place, CalculationMeter meter) {
		return switch (value) {
			case null -> throw FailedCalculationException.wrongType(place, "a value other than `null`", ValueType.NULL);
			case String text -> text;
			default -> ValueJson.textOf(value, place, meter);
		};
	}

}
