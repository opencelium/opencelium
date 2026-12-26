package io.opencelium.execution.script;

import java.io.Writer;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.execution.path.RunJson;

/**
 * Writes the inputs of a script as 1 JSON object. A number that JavaScript cannot hold exactly becomes a text with each of
 * its digits and without an exponent, at each depth of an input.
 * <p>
 * Many inputs can have 1 large value of the run, so the text can be far larger than the values. The write stops at its
 * limit, and it needs 2 times the memory of the text or less: for the pieces of the text, and then for the full text.
 */
final class InputsText {

	/** JavaScript holds each whole number up to this one exactly, and also its negative. */
	private static final BigDecimal LARGEST_EXACT_NUMBER = BigDecimal.valueOf(9_007_199_254_740_991L);

	private InputsText() {
	}

	/**
	 * @param inputs         the value of each input by its name, as {@link ScriptRunner#run} describes it
	 * @param mostCharacters the most characters that the text can have
	 * @return the text; empty when it is longer, when an input has more levels than a value of a run can have, and when the
	 *         thread is interrupted
	 */
	static Optional<String> of(Map<String, ?> inputs, long mostCharacters) {
		LimitedText text = new LimitedText(mostCharacters);
		try {
			return RunJson.write(inputs, text, InputsText::textOf) ? Optional.of(text.complete()) : Optional.empty();
		}
		catch (WriteEnd _) {
			return Optional.empty();
		}
	}

	private static String textOf(Number number) {
		BigDecimal exact = number instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
		return exact.abs().compareTo(LARGEST_EXACT_NUMBER) > 0 ? "\"" + exact.toPlainString() + "\""
				: number.toString();
	}

	/**
	 * Keeps the text that the JSON writer gives in parts. A part can have only 1 or 2 characters, for example in a text with
	 * many line breaks, and an object for each of them would need far more memory than its characters. So the parts first go
	 * into a larger piece.
	 */
	private static final class LimitedText extends Writer {

		private static final int CHARACTERS_OF_A_PIECE = 64 * 1024;

		private final long mostCharacters;

		private final List<String> pieces = new ArrayList<>();

		private final StringBuilder nextPiece = new StringBuilder(CHARACTERS_OF_A_PIECE);

		private long characters;

		LimitedText(long mostCharacters) {
			this.mostCharacters = mostCharacters;
		}

		@Override
		public void write(char[] buffer, int offset, int length) {
			// Nobody waits for the text after an interrupt, and the thread has other work.
			if (length > mostCharacters - characters || Thread.currentThread().isInterrupted()) {
				throw new WriteEnd();
			}
			characters += length;
			nextPiece.append(buffer, offset, length);
			if (nextPiece.length() >= CHARACTERS_OF_A_PIECE) {
				endPiece();
			}
		}

		private void endPiece() {
			pieces.add(nextPiece.toString());
			nextPiece.setLength(0);
		}

		@Override
		public void flush() {
			// The text is complete after each part.
		}

		@Override
		public void close() {
			// The text has no resource.
		}

		/** A join makes the full text at its place in the memory, and a builder would need a third copy. */
		String complete() {
			endPiece();
			return String.join("", pieces);
		}

	}

	/** Ends the write before the end of the text. It has no message and no stack trace. */
	private static final class WriteEnd extends RuntimeException {

		private static final long serialVersionUID = 1L;

		WriteEnd() {
			super(null, null, false, false);
		}

	}

}
