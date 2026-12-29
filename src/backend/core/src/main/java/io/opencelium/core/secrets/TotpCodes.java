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

public final class TotpCodes {

	private static final String HMAC_SHA1 = "HmacSHA1";

	private static final long TIME_STEP_SECONDS = 30;

	private static final int WINDOW = 1;

	private static final int DIGITS = 6;

	private static final int CODE_MODULUS = 1_000_000;

	private final SecretProvider secrets;

	TotpCodes(SecretProvider secrets) {
		this.secrets = secrets;
	}

	/**
	 * When 2 of the time steps have the same code, the later one is the result: a caller that accepts only a step after
	 * the last accepted one then refuses this code the second time.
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
			// No stop after a match and no Arrays.equals: the time must not show how much of a code is correct.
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
