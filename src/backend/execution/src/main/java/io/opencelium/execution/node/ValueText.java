package io.opencelium.execution.node;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * The text of a JSON value in a part of a request that has no JSON types: a URL, a parameter, a header, a field of a form
 * and a text body. A text stays as it is, and a number keeps each of its digits and has no exponent.
 */
final class ValueText {

	/** The most digits of a number, before and after the point together. */
	static final int MAX_DIGITS = 1000;

	private ValueText() {
	}

	/**
	 * @param value  the value of a field of a node, which is not open
	 * @param texts  gives the text that goes into the text of the value for each text of the node
	 * @param field  the field of the value
	 * @param errors gets the error of the field when the value has no text
	 * @return the text of the value; empty for {@code null}, a list, an object and a number with more than
	 *         {@value #MAX_DIGITS} digits
	 * @throws RuntimeException the exception of {@code texts}, as it is
	 */
	static Optional<String> of(Object value, UnaryOperator<String> texts, NodeField field, NodeErrors errors) {
		return switch (value) {
			case String text -> Optional.of(texts.apply(text));
			case RunText text -> Optional.of(text.with(texts));
			case RunValue(String text) -> Optional.of(text);
			case RunValue(Object json) when json == null -> {
				errors.nullOfAReference(field, field.acceptsNull());
				yield Optional.empty();
			}
			case Boolean truth -> Optional.of(truth.toString());
			case Number number -> ofNumber(number, field, errors);
			case null, default -> {
				errors.noSingleValue(field);
				yield Optional.empty();
			}
		};
	}

	private static Optional<String> ofNumber(Number number, NodeField field, NodeErrors errors) {
		if (hasTooManyDigits(number)) {
			errors.tooManyDigits(field);
			return Optional.empty();
		}
		return Optional.of(exact(number).toPlainString());
	}

	/** @return {@code true} when the text of the number, without an exponent, has more than {@value #MAX_DIGITS} digits */
	static boolean hasTooManyDigits(Number number) {
		// A list of a run can have millions of these numbers, and none of them has so many digits.
		boolean isShort = number instanceof Integer || number instanceof Long;
		return !isShort && digitsOf(exact(number)) > MAX_DIGITS;
	}

	private static BigDecimal exact(Number number) {
		return number instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
	}

	/** Counts the digits of the text before it exists: a number with a large exponent has a text of gigabytes. */
	private static long digitsOf(BigDecimal number) {
		if (number.scale() > 0) {
			// The text has 1 digit or more before the point, also for a number below 1.
			return Math.max(number.precision(), number.scale() + 1L);
		}
		return number.signum() == 0 ? 1 : number.precision() - (long) number.scale();
	}

}
