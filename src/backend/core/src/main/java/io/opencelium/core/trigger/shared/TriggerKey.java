package io.opencelium.core.trigger.shared;

import java.security.SecureRandom;
import java.util.Base64;

public final class TriggerKey {

	private static final int BYTES = 16;

	/// The next key must not be guessable from the last one, so that a key shows nothing about another make.
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder FORM = Base64.getUrlEncoder().withoutPadding();

	private TriggerKey() {
	}

	public static String make() {
		byte[] bytes = new byte[BYTES];
		RANDOM.nextBytes(bytes);
		return FORM.encodeToString(bytes);
	}

}
