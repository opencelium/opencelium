package io.opencelium.core.trigger.webhook;

import java.security.SecureRandom;
import java.util.Base64;

final class RandomText {

	private static final int BYTES = 32;

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder FORM = Base64.getUrlEncoder().withoutPadding();

	private RandomText() {
	}

	static String of32Bytes() {
		byte[] bytes = new byte[BYTES];
		RANDOM.nextBytes(bytes);
		return FORM.encodeToString(bytes);
	}

}
