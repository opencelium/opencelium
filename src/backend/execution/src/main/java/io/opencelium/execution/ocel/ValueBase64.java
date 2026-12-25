package io.opencelium.execution.ocel;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * Changes a text of a run into its Base64 form, and a Base64 form into its text, in the limits of 1 calculation. The
 * Base64 form has the standard characters and the UTF-8 bytes of the text. The work goes in parts of some thousand
 * characters, and the {@link CalculationMeter} counts each part.
 */
final class ValueBase64 {

	/** The bytes of a part. 3 bytes give 4 characters, so only the last part can have {@code =} at its end. */
	private static final int BYTES_OF_A_PART = 3 * 2_048;

	private static final int CHARACTERS_OF_A_PART = 4 * 2_048;

	/** The most bytes of the start of a character that a part can leave for the next one. */
	private static final int BYTES_OF_A_STARTED_CHARACTER = 3;

	/** UTF-8 has no form for a half of a character with 2 UTF-16 units. The character U+FFFD is then in its place. */
	private static final byte[] REPLACEMENT_CHARACTER = "\uFFFD".getBytes(StandardCharsets.UTF_8);

	private ValueBase64() {
	}

	/**
	 * Gives a Base64 form for each text. The text can be a secret, so no content of it gives an error.
	 *
	 * @param position the start of the function that reads the text, for an error of a limit
	 * @return the Base64 form with its {@code =} characters, in 1 line
	 */
	static String formOf(String text, int position, CalculationMeter meter) {
		CountedText form = new CountedText(position, meter);
		CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder()
			.onMalformedInput(CodingErrorAction.REPLACE)
			.replaceWith(REPLACEMENT_CHARACTER);
		CharBuffer characters = CharBuffer.wrap(text);
		ByteBuffer bytes = ByteBuffer.allocate(BYTES_OF_A_PART);
		boolean last;
		do {
			last = encoder.encode(characters, bytes, true).isUnderflow();
			bytes.flip();
			int length = last ? bytes.limit() : bytes.limit() - bytes.limit() % 3;
			form.append(Base64.getEncoder().encodeToString(Arrays.copyOf(bytes.array(), length)));
			bytes.position(length).compact();
		}
		while (!last);
		return form.complete();
	}

	/**
	 * Gives the text of a Base64 form. White space can be at each place, and the {@code =} characters at the end are
	 * complete or absent.
	 *
	 * @param form  the Base64 form, also a text that is none
	 * @param place the place that reads the form
	 * @throws FailedCalculationException when the text is no Base64 form of a UTF-8 text, or above a limit
	 */
	static String textOf(String form, ReadingPlace place, CalculationMeter meter) {
		return new FormReader(place, meter).textOf(form);
	}

	/** 1 read of a Base64 form. It keeps the characters of 1 part, and the start of a character between 2 parts. */
	private static final class FormReader {

		private final ReadingPlace place;

		private final CalculationMeter meter;

		private final CountedText text;

		private final byte[] form = new byte[CHARACTERS_OF_A_PART];

		private int length;

		/** It refuses each byte that is not correct in UTF-8. */
		private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();

		private final ByteBuffer bytes = ByteBuffer.allocate(BYTES_OF_A_STARTED_CHARACTER + BYTES_OF_A_PART);

		/** 1 byte gives 1 character or less, so this buffer is always large enough. */
		private final CharBuffer characters = CharBuffer.allocate(bytes.capacity());

		FormReader(ReadingPlace place, CalculationMeter meter) {
			this.place = place;
			this.meter = meter;
			this.text = new CountedText(place.position(), meter);
		}

		String textOf(String fullForm) {
			for (int index = 0; index < fullForm.length(); index++) {
				meter.step(place.position());
				char character = fullForm.charAt(index);
				if (UnicodeText.isWhiteSpace(character)) {
					continue;
				}
				if (character > Byte.MAX_VALUE) {
					throw noForm();
				}
				if (length == form.length) {
					readPart(false);
				}
				form[length++] = (byte) character;
			}
			readPart(true);
			return text.complete();
		}

		/** @param last {@code false} when the form has more characters after this part */
		private void readPart(boolean last) {
			byte[] part = bytesOfThePart();
			if (!last && part.length < BYTES_OF_A_PART) {
				// The part has an = at its end, and more characters are after it.
				throw noForm();
			}
			bytes.put(part).flip();
			if (decoder.decode(bytes, characters, last).isError()) {
				throw noForm();
			}
			bytes.compact();
			text.append(characters.array(), 0, characters.position());
			characters.clear();
			length = 0;
		}

		private byte[] bytesOfThePart() {
			try {
				return Base64.getDecoder().decode(Arrays.copyOf(form, length));
			}
			catch (IllegalArgumentException refused) {
				// The message of the library shows a character of the form.
				throw noForm();
			}
		}

		private FailedCalculationException noForm() {
			return FailedCalculationException.otherContent(place, "the standard Base64 form of a UTF-8 text");
		}

	}

}
