package io.opencelium.execution.ocel;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

final class ValueBase64 {

	/** 3 bytes give 4 characters, so only the last part can have {@code =} at its end. */
	private static final int BYTES_OF_A_PART = 3 * 2_048;

	private static final int CHARACTERS_OF_A_PART = 4 * 2_048;

	private static final int BYTES_OF_A_STARTED_CHARACTER = 3;

	private static final byte[] REPLACEMENT_CHARACTER = "\uFFFD".getBytes(StandardCharsets.UTF_8);

	private ValueBase64() {
	}

	/** Gives a form also for a half of a surrogate pair: an error would show a part of a secret text. */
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

	static String textOf(String form, ReadingPlace place, CalculationMeter meter) {
		return new FormReader(place, meter).textOf(form);
	}

	private static final class FormReader {

		private final ReadingPlace place;

		private final CalculationMeter meter;

		private final CountedText text;

		private final byte[] form = new byte[CHARACTERS_OF_A_PART];

		private int length;

		private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();

		private final ByteBuffer bytes = ByteBuffer.allocate(BYTES_OF_A_STARTED_CHARACTER + BYTES_OF_A_PART);

		/** Always large enough: in a smaller buffer, the decoder would stop without an error. */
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

		private void readPart(boolean last) {
			byte[] part = bytesOfThePart();
			// The part has an = at its end, and more characters are after it.
			if (!last && part.length < BYTES_OF_A_PART) {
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
				// The message of the library shows a character of the form, so it must not go out.
				throw noForm();
			}
		}

		private FailedCalculationException noForm() {
			return FailedCalculationException.otherContent(place, "the standard Base64 form of a UTF-8 text");
		}

	}

}
