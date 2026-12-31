package io.opencelium.core.workflow.shared;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/// The keys of a stored workflow and of a stored workflow template.
public final class StoredKeys {

	private static final int KEY_BYTES = 16;

	/// The next key must not be guessable from the last one, so that a key shows nothing about another make.
	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder KEY_FORM = Base64.getUrlEncoder().withoutPadding();

	private StoredKeys() {
	}

	public static String newKey() {
		byte[] bytes = new byte[KEY_BYTES];
		RANDOM.nextBytes(bytes);
		return KEY_FORM.encodeToString(bytes);
	}

	/// The database keeps the result, and the unique index compares it: another rule here needs a change of each stored
	/// document.
	public static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

}
