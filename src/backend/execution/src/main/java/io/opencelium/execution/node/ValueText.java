package io.opencelium.execution.node;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.function.UnaryOperator;

final class ValueText {

	static final int MAX_DIGITS = 1000;

	private ValueText() {
	}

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

	static boolean hasTooManyDigits(Number number) {
		// Without a BigDecimal for each of these numbers, because a list of a run can have millions of them.
		boolean isShort = number instanceof Integer || number instanceof Long;
		return !isShort && digitsOf(exact(number)) > MAX_DIGITS;
	}

	private static BigDecimal exact(Number number) {
		return number instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
	}

	/**
	 * Counts the digits before the text exists, because a number with a large exponent can have a text of gigabytes.
	 */
	private static long digitsOf(BigDecimal number) {
		if (number.scale() > 0) {
			return Math.max(number.precision(), number.scale() + 1L);
		}
		return number.signum() == 0 ? 1 : number.precision() - (long) number.scale();
	}

}
