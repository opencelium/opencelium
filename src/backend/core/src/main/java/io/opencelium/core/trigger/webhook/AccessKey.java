package io.opencelium.core.trigger.webhook;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import org.jspecify.annotations.Nullable;

record AccessKey(String text) {

	private static final Base64.Encoder FORM = Base64.getUrlEncoder().withoutPadding();

	static AccessKey make() {
		return new AccessKey(RandomText.of32Bytes());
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
	/// `expected` is null for a webhook without an access key, for which each access key is incorrect.
	boolean hasHash(@Nullable String expected) {
		return expected != null && MessageDigest.isEqual(hash().getBytes(StandardCharsets.US_ASCII),
				expected.getBytes(StandardCharsets.US_ASCII));
	}

	/// Without the text: a log line can show the text of a record.
	@Override
	public String toString() {
		return "AccessKey[text=****]";
	}

}
