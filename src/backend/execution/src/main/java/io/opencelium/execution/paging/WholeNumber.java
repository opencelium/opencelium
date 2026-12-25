package io.opencelium.execution.paging;

import java.math.BigDecimal;
import java.util.OptionalLong;

/**
 * Reads a whole number of 0 or more from a JSON value of an external system or of a workflow. Such a number can have a
 * very large exponent, and all its digits would fill the memory, so the class never writes them.
 */
public final class WholeNumber {

	/** Each number with this many digits is a {@code long}. */
	private static final int MAX_DIGITS = 18;

	/** The first number that has too many digits after 1 more digit. */
	private static final long FULL = 100_000_000_000_000_000L;

	private WholeNumber() {
	}

	/**
	 * @param value a JSON value
	 * @return the number, also for a text that has the digits 0 to 9 and no other character; empty for each other value,
	 *         and for a number that has more than {@value #MAX_DIGITS} digits without the zeros before it
	 */
	public static OptionalLong of(Object value) {
		return switch (value) {
			case String text -> ofText(text);
			case BigDecimal number -> ofNumber(number);
			case Number number -> ofNumber(new BigDecimal(number.toString()));
			case null, default -> OptionalLong.empty();
		};
	}

	private static OptionalLong ofText(String text) {
		if (text.isEmpty()) {
			return OptionalLong.empty();
		}
		long number = 0;
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (character < '0' || character > '9' || number >= FULL) {
				return OptionalLong.empty();
			}
			number = number * 10 + (character - '0');
		}
		return OptionalLong.of(number);
	}

	private static OptionalLong ofNumber(BigDecimal number) {
		if (number.signum() == 0) {
			return OptionalLong.of(0);
		}
		long digitsBeforeThePoint = (long) number.precision() - number.scale();
		if (number.signum() < 0 || digitsBeforeThePoint > MAX_DIGITS || number.stripTrailingZeros().scale() > 0) {
			return OptionalLong.empty();
		}
		return OptionalLong.of(number.longValueExact());
	}

}
