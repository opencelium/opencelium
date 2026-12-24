package io.opencelium.execution.ocel;

import java.math.BigDecimal;

/**
 * Gives the text of a value of a run for an operator that reads a text. A text stays the same. A number gives each of its
 * digits and no exponent, for example {@code 1000} for {@code 1e3}.
 */
final class ValueText {

	private ValueText() {
	}

	/**
	 * @param value the JSON value, as {@link ValueAnswer.Value} describes it. An operator has its own result for
	 *              {@code null}, so {@code null} is not permitted here.
	 * @param place the place that reads the value
	 * @throws FailedCalculationException when the value is no text and no number, or when the text of a number has too many
	 *                                    digits
	 */
	static String of(Object value, ReadingPlace place) {
		return switch (value) {
			case String text -> text;
			case Number number -> ofNumber(NumberReader.exactOf(number), place);
			case null, default ->
				throw FailedCalculationException.wrongType(place, "a text, a number or `null`", ValueType.of(value));
		};
	}

	private static String ofNumber(BigDecimal number, ReadingPlace place) {
		if (digitsOf(number) > NumberReader.MAX_DIGITS) {
			throw FailedCalculationException.tooManyDigits(place);
		}
		return number.toPlainString();
	}

	/** Counts the digits of the text before it exists: the text of a number with a large exponent can fill the memory. */
	private static long digitsOf(BigDecimal number) {
		if (number.scale() > 0) {
			// The text has 1 digit or more before the point, also for a number below 1.
			return Math.max(number.precision(), number.scale() + 1L);
		}
		return number.signum() == 0 ? 1 : number.precision() - (long) number.scale();
	}

}
