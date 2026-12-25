package io.opencelium.execution.paging;

import java.io.Writer;
import java.math.BigDecimal;
import java.util.Optional;

import io.opencelium.execution.path.RunJson;

/**
 * Writes the text by which 2 cursors are compared: the JSON text of the cursor, in which a number has 1 text for all of
 * its forms. So {@code 7}, {@code 7.0} and {@code 70E-1} are 1 cursor, and the text {@code "7"} is another one. The order
 * of the members of an object is important.
 * <p>
 * The external system decides the size of a cursor, and a small part of a page can have a large JSON text. So the write
 * stops at the limit {@value PageSequence#MAX_CHARACTERS}, before the text is complete.
 */
final class CursorText {

	private static final char EXPONENT = 'E';

	private static final char ZERO = '0';

	private CursorText() {
	}

	/**
	 * @param cursor a JSON value
	 * @return the text; empty when the JSON text of the cursor has more than {@value PageSequence#MAX_CHARACTERS}
	 *         characters, and for a value with more levels than the body of a page can have
	 */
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
	 * The digits without the zeros at the end, and the exponent of the last digit. The text never has the zeros of a
	 * large exponent, because {@code 1E+999999999} would need 1 GB.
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

	/** Keeps the text that the JSON writer gives in parts, until the JSON text is above the limit. */
	private static final class LimitedText extends Writer {

		private final StringBuilder text = new StringBuilder();

		/** The characters of the JSON text less the ones of the comparable text, for all numbers until now. */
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
			// The text is complete after each part.
		}

		@Override
		public void close() {
			// The text has no resource.
		}

		String complete() {
			return text.toString();
		}

	}

	/** Ends the write. It has no message and no stack trace. */
	private static final class LimitReached extends RuntimeException {

		private static final long serialVersionUID = 1L;

		LimitReached() {
			super(null, null, false, false);
		}

	}

}
