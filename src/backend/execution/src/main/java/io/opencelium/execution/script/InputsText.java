package io.opencelium.execution.script;

import java.io.Writer;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.execution.path.RunJson;

final class InputsText {

	/** Above it, JavaScript changes the last digits. Digits after the point are not examined and can get lost. */
	private static final BigDecimal LARGEST_EXACT_NUMBER = BigDecimal.valueOf(9_007_199_254_740_991L);

	private InputsText() {
	}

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

	/** A part of the writer can have 1 or 2 characters: an object for each would need far more memory than they do. */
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
		}

		@Override
		public void close() {
		}

		/** A join makes the full text at its place in the memory. A builder would need a third copy. */
		String complete() {
			endPiece();
			return String.join("", pieces);
		}

	}

	private static final class WriteEnd extends RuntimeException {

		private static final long serialVersionUID = 1L;

		WriteEnd() {
			super(null, null, false, false);
		}

	}

}
