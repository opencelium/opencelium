package io.opencelium.core.testsupport.fixture;

import java.io.ByteArrayOutputStream;

/**
 * What an authenticator app does with the TOTP secret of a setup response, written out here so that a test does not
 * depend on the code of core that it tests: it reads the Base32 text of RFC 4648 back into the bytes of the TOTP
 * secret.
 */
public final class TotpFixture {

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

	private static final int BITS_PER_CHARACTER = 5;

	private TotpFixture() {
	}

	/**
	 * The bytes of the TOTP secret of a Base32 text. The text has the upper-case alphabet of RFC 4648, and the padding
	 * {@code =} at its end is optional.
	 *
	 * @throws IllegalArgumentException when a character of the text is not in the alphabet, or a {@code =} is not at
	 *                                  the end
	 */
	public static byte[] secretBytes(String base32Text) {
		String text = base32Text.replaceFirst("=+$", "");
		var bytes = new ByteArrayOutputStream();
		int buffer = 0;
		int bitsInBuffer = 0;
		for (int i = 0; i < text.length(); i++) {
			int value = ALPHABET.indexOf(text.charAt(i));
			if (value < 0) {
				throw new IllegalArgumentException("The character at the index " + i + " is not Base32.");
			}
			buffer = (buffer << BITS_PER_CHARACTER) | value;
			bitsInBuffer += BITS_PER_CHARACTER;
			if (bitsInBuffer >= Byte.SIZE) {
				bitsInBuffer -= Byte.SIZE;
				bytes.write((buffer >> bitsInBuffer) & 0xFF);
			}
		}
		return bytes.toByteArray();
	}

}
