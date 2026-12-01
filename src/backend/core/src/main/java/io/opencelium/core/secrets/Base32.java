package io.opencelium.core.secrets;

/**
 * The Base32 encoding of RFC 4648: the text form of a TOTP secret that an authenticator app reads.
 */
final class Base32 {

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

	private static final int BITS_PER_CHARACTER = 5;

	/** The text of RFC 4648 has a multiple of 8 characters, so that the padding {@code =} completes the last group. */
	private static final int GROUP_LENGTH = 8;

	private Base32() {
	}

	/**
	 * @param bytes the bytes to encode; the method does not change them
	 * @return the Base32 text of the bytes with the alphabet and the padding of RFC 4648
	 */
	static String encode(byte[] bytes) {
		StringBuilder text = new StringBuilder((bytes.length + 4) / 5 * GROUP_LENGTH);
		int buffer = 0;
		int bitsInBuffer = 0;
		for (byte value : bytes) {
			// The mask keeps the 8 bits of the byte: the sign of a byte in Java must not add bits.
			buffer = (buffer << Byte.SIZE) | (value & 0xFF);
			bitsInBuffer += Byte.SIZE;
			while (bitsInBuffer >= BITS_PER_CHARACTER) {
				bitsInBuffer -= BITS_PER_CHARACTER;
				text.append(ALPHABET.charAt((buffer >> bitsInBuffer) & 0x1F));
			}
			// Only the bits that no character has used yet stay in the buffer.
			buffer &= (1 << bitsInBuffer) - 1;
		}
		if (bitsInBuffer > 0) {
			text.append(ALPHABET.charAt((buffer << (BITS_PER_CHARACTER - bitsInBuffer)) & 0x1F));
		}
		while (text.length() % GROUP_LENGTH != 0) {
			text.append('=');
		}
		return text.toString();
	}

}
