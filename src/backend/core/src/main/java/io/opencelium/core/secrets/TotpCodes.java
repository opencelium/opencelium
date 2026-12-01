package io.opencelium.core.secrets;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.OptionalLong;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;

/**
 * Compares a TOTP code with a TOTP secret of the secret provider: the TOTP code of RFC 6238 with HMAC-SHA1, 6 digits
 * and a time step of 30 seconds from the start of the epoch. A code of the time step of the instant, of the step before
 * it or of the step after it is accepted. The caller gets only the accepted time step, never the TOTP secret, and the
 * plaintext of the TOTP secret is zeroed after each comparison.
 * <p>
 * The comparison of the codes takes the same time for a correct digit and for a wrong one, and it calculates the codes
 * of all 3 time steps, so that the time does not show how close a wrong code is. A code that is not exactly 6 ASCII
 * digits never reaches the secret provider.
 */
public final class TotpCodes {

	private static final String HMAC_SHA1 = "HmacSHA1";

	private static final long TIME_STEP_SECONDS = 30;

	/** The number of time steps before and after the step of the instant that core accepts, for a clock that differs. */
	private static final int WINDOW = 1;

	private static final int DIGITS = 6;

	private static final int CODE_MODULUS = 1_000_000;

	private final SecretProvider secrets;

	TotpCodes(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/**
	 * @param secret the secret reference of the TOTP secret
	 * @param code   the TOTP code that the person gives
	 * @param at     the instant of the comparison
	 * @return the time step whose TOTP code is the code: the step of the instant, the step before it or the step after
	 *         it; nothing when no step of these 3 has the code, or the code is not 6 digits. When the codes of 2 of the
	 *         steps are the same, the later step is the result, so that a caller that accepts only a step after the
	 *         last accepted one also refuses this code the second time.
	 */
	public OptionalLong acceptedTimeStep(SecretReference secret, String code, Instant at) {
		byte[] given = asciiDigits(code);
		if (given == null) {
			return OptionalLong.empty();
		}
		long currentStep = Math.floorDiv(at.getEpochSecond(), TIME_STEP_SECONDS);
		byte[] key = secrets.read(secret);
		try {
			Mac mac = Mac.getInstance(HMAC_SHA1);
			mac.init(new SecretKeySpec(key, HMAC_SHA1));
			boolean found = false;
			long accepted = 0;
			for (long step = currentStep + WINDOW; step >= currentStep - WINDOW; step--) {
				byte[] expected = codeOf(mac, step);
				boolean same = MessageDigest.isEqual(expected, given);
				Arrays.fill(expected, (byte) 0);
				if (same && !found) {
					found = true;
					accepted = step;
				}
			}
			return found ? OptionalLong.of(accepted) : OptionalLong.empty();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("The JDK has no " + HMAC_SHA1 + ".", ex);
		}
		finally {
			Arrays.fill(key, (byte) 0);
			Arrays.fill(given, (byte) 0);
		}
	}

	/**
	 * The TOTP code of a time step as 6 ASCII digits, with leading zeros: the dynamic truncation of the HMAC-SHA1 of
	 * the time step as 8 bytes in big-endian order.
	 */
	private static byte[] codeOf(Mac mac, long timeStep) {
		byte[] hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(timeStep).array());
		int offset = hash[hash.length - 1] & 0x0F;
		int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16)
				| ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
		Arrays.fill(hash, (byte) 0);
		int value = binary % CODE_MODULUS;
		byte[] digits = new byte[DIGITS];
		for (int position = DIGITS - 1; position >= 0; position--) {
			digits[position] = (byte) ('0' + value % 10);
			value /= 10;
		}
		return digits;
	}

	/** The code as bytes, or {@code null} when it is not exactly {@value #DIGITS} characters of {@code 0} to {@code 9}. */
	private static byte[] asciiDigits(String code) {
		if (code == null || code.length() != DIGITS) {
			return null;
		}
		byte[] digits = new byte[DIGITS];
		for (int position = 0; position < DIGITS; position++) {
			char character = code.charAt(position);
			if (character < '0' || character > '9') {
				return null;
			}
			digits[position] = (byte) character;
		}
		return digits;
	}

}
