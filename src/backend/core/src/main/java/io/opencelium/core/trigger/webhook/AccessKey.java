package io.opencelium.core.trigger.webhook;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

record AccessKey(String text) {

	private static final int BYTES = 32;

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder FORM = Base64.getUrlEncoder().withoutPadding();

	static AccessKey make() {
		byte[] bytes = new byte[BYTES];
		RANDOM.nextBytes(bytes);
		return new AccessKey(FORM.encodeToString(bytes));
	}

	/// No slow password hash is necessary: nobody can try all values of 32 random bytes.
	String hash() {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
			return FORM.encodeToString(hash);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Each JVM has SHA-256.", ex);
		}
	}

	/// In constant time: the time of the answer to a call must not show how much of a hash is correct.
	boolean hasHash(String expected) {
		return MessageDigest.isEqual(hash().getBytes(StandardCharsets.US_ASCII),
				expected.getBytes(StandardCharsets.US_ASCII));
	}

	/// Without the text: a log line can show the text of a record.
	@Override
	public String toString() {
		return "AccessKey[text=****]";
	}

}
