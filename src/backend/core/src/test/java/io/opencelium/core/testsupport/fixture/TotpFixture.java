package io.opencelium.core.testsupport.fixture;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * What an authenticator app does with the TOTP secret of a setup response, written out here so that a test does not
 * depend on the code of core that it tests: it reads the Base32 text of RFC 4648 back into the bytes of the TOTP
 * secret, and it calculates the TOTP code of RFC 6238 that the app shows at an instant: HMAC-SHA1, 6 digits, a time
 * step of 30 seconds from the start of the epoch.
 */
public final class TotpFixture {

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

	private static final int BITS_PER_CHARACTER = 5;

	private static final String HMAC_SHA1 = "HmacSHA1";

	private static final long TIME_STEP_SECONDS = 30;

	private static final int DIGITS = 6;

	private static final int CODE_MODULUS = 1_000_000;

	/** The number of the 10-digit values of a recovery code: 10,000,000,000. */
	private static final long RECOVERY_CODE_VALUES = 10_000_000_000L;

	private static final SecureRandom RANDOM = new SecureRandom();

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

	/** The time step of RFC 6238 that holds the instant: the number of whole 30-second steps since the epoch. */
	public static long timeStep(Instant at) {
		return Math.floorDiv(at.getEpochSecond(), TIME_STEP_SECONDS);
	}

	/** The 6-digit TOTP code that an authenticator app shows at the instant for the TOTP secret of the Base32 text. */
	public static String code(String base32Text, Instant at) {
		return codeOfTimeStep(secretBytes(base32Text), timeStep(at));
	}

	/**
	 * The 6-digit TOTP code of the time step: the dynamic truncation of the HMAC-SHA1 of the time step, as 8 bytes in
	 * big-endian order, with leading zeros.
	 */
	public static String codeOfTimeStep(byte[] secret, long timeStep) {
		byte[] hash;
		try {
			Mac mac = Mac.getInstance(HMAC_SHA1);
			mac.init(new SecretKeySpec(secret, HMAC_SHA1));
			hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(timeStep).array());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("The JDK has no " + HMAC_SHA1 + ".", ex);
		}
		int offset = hash[hash.length - 1] & 0x0F;
		int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16)
				| ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
		return String.format("%0" + DIGITS + "d", binary % CODE_MODULUS);
	}

	/**
	 * A code of 6 digits that is not the TOTP code of the instant, and not the code of the time step before or after
	 * it: a wrong TOTP code for each core that accepts the codes of these 3 time steps.
	 */
	public static String wrongCode(String base32Text, Instant at) {
		byte[] secret = secretBytes(base32Text);
		long step = timeStep(at);
		// A set that accepts the same code twice: 2 adjacent time steps can have the same code.
		Set<String> accepted = new HashSet<>(List.of(codeOfTimeStep(secret, step - 1), codeOfTimeStep(secret, step),
				codeOfTimeStep(secret, step + 1)));
		int candidate = (Integer.parseInt(codeOfTimeStep(secret, step)) + CODE_MODULUS / 2) % CODE_MODULUS;
		while (accepted.contains(String.format("%0" + DIGITS + "d", candidate))) {
			candidate = (candidate + 1) % CODE_MODULUS;
		}
		return String.format("%0" + DIGITS + "d", candidate);
	}

	/**
	 * A random value of 10 digits, the form of a recovery code, that is not 1 of the recovery codes: a wrong recovery
	 * code for the OpenCelium user of these recovery codes.
	 */
	public static String wrongRecoveryCode(List<String> recoveryCodes) {
		String code;
		do {
			code = String.format("%010d", Math.floorMod(RANDOM.nextLong(), RECOVERY_CODE_VALUES));
		}
		while (recoveryCodes.contains(code));
		return code;
	}

	/**
	 * The pattern of a code of digits, a TOTP code or a recovery code, as a whole number in a text: no digit right
	 * before it or right after it. Thus a code is not found in a longer number, for example a process ID in a log line.
	 */
	public static Pattern asAWholeNumber(String code) {
		return Pattern.compile("(?<![0-9])" + Pattern.quote(code) + "(?![0-9])");
	}

}
