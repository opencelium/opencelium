package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.interfaces.EdECPrivateKey;
import java.security.interfaces.XECPrivateKey;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.StringJoiner;

/**
 * A search for a byte sequence, for a test that looks for a plaintext in stored bytes, and the forms in which Spring
 * writes bytes to the log, for a test that looks for a plaintext in the log.
 */
public final class Bytes {

	private Bytes() {
	}

	/** @return {@code true} when {@code part} occurs in {@code bytes} */
	public static boolean contains(byte[] bytes, byte[] part) {
		for (int start = 0; start + part.length <= bytes.length; start++) {
			if (Arrays.equals(bytes, start, start + part.length, part, 0, part.length)) {
				return true;
			}
		}
		return false;
	}

	/** The 32 bytes of a private key of X25519 or Ed25519, without the bytes that a key format puts around them. */
	public static byte[] of(PrivateKey key) {
		return switch (key) {
			case XECPrivateKey engine -> engine.getScalar().orElseThrow();
			case EdECPrivateKey signature -> signature.getBytes().orElseThrow();
			default -> throw new AssertionError("Not a private key of X25519 or Ed25519: " + key.getAlgorithm());
		};
	}

	/** The UTF-8 bytes of the text as Spring 7 writes a body of bytes to the log, for example {@code 7b22}. */
	public static String asHexadecimalNumbers(String text) {
		return HexFormat.of().formatHex(text.getBytes(StandardCharsets.UTF_8));
	}

	/** The UTF-8 bytes of the text as Spring 6 writes a body of bytes to the log, for example {@code 123, 34}. */
	public static String asDecimalNumbers(String text) {
		StringJoiner numbers = new StringJoiner(", ");
		for (byte next : text.getBytes(StandardCharsets.UTF_8)) {
			numbers.add(String.valueOf(next));
		}
		return numbers.toString();
	}

}
