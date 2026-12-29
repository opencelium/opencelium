package io.opencelium.core.secrets;

final class Base32 {

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

	private static final int BITS_PER_CHARACTER = 5;

	private static final int GROUP_LENGTH = 8;

	private Base32() {
	}

	static String encode(byte[] bytes) {
		StringBuilder text = new StringBuilder((bytes.length + 4) / 5 * GROUP_LENGTH);
		int buffer = 0;
		int bitsInBuffer = 0;
		for (byte value : bytes) {
			buffer = (buffer << Byte.SIZE) | (value & 0xFF);
			bitsInBuffer += Byte.SIZE;
			while (bitsInBuffer >= BITS_PER_CHARACTER) {
				bitsInBuffer -= BITS_PER_CHARACTER;
				text.append(ALPHABET.charAt((buffer >> bitsInBuffer) & 0x1F));
			}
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
