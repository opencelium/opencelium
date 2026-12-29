package io.opencelium.execution.paging;

import java.io.Writer;
import java.math.BigDecimal;
import java.util.Optional;

import io.opencelium.execution.path.RunJson;

final class CursorText {

	private static final char EXPONENT = 'E';

	private static final char ZERO = '0';

	private CursorText() {
	}

	static Optional<String> of(Object cursor) {
		LimitedText text = new LimitedText();
		try {
			return RunJson.write(cursor, text, text::textOf) ? Optional.of(text.complete()) : Optional.empty();
		}
		catch (LimitReached tooLong) {
			return Optional.empty();
		}
	}

	/**
	 * The same text for {@code 7}, {@code 7.0} and {@code 70E-1}, which are 1 cursor. It never has the zeros of a large
	 * exponent, because {@code 1E+999999999} would need 1 GB.
	 */
	private static String comparableTextOf(Number number) {
		BigDecimal exact = number instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
		if (exact.signum() == 0) {
			return String.valueOf(ZERO);
		}
		String digits = exact.unscaledValue().toString();
		int end = digits.length();
		while (digits.charAt(end - 1) == ZERO) {
			end--;
		}
		return digits.substring(0, end) + EXPONENT + (digits.length() - end - (long) exact.scale());
	}

	private static final class LimitedText extends Writer {

		private final StringBuilder text = new StringBuilder();

		/** The limit is for the JSON text of the cursor, and the comparable text of a number has another length. */
		private long differenceOfTheNumbers;

		String textOf(Number number) {
			String comparable = comparableTextOf(number);
			differenceOfTheNumbers += RunJson.textOf(number).orElseThrow().length() - comparable.length();
			return comparable;
		}

		@Override
		public void write(char[] buffer, int offset, int length) {
			if (text.length() + differenceOfTheNumbers + length > PageSequence.MAX_CHARACTERS) {
				throw new LimitReached();
			}
			text.append(buffer, offset, length);
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

		String complete() {
			return text.toString();
		}

	}

	private static final class LimitReached extends RuntimeException {

		private static final long serialVersionUID = 1L;

		LimitReached() {
			super(null, null, false, false);
		}

	}

}
