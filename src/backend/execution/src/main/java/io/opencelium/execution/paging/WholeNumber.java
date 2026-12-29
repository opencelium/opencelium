package io.opencelium.execution.paging;

import java.math.BigDecimal;
import java.util.OptionalLong;

/** A number can have a very large exponent, and all its digits would fill the memory, so no method writes them. */
public final class WholeNumber {

	private static final int MAX_DIGITS = 18;

	private static final long FULL = 100_000_000_000_000_000L;

	private WholeNumber() {
	}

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
