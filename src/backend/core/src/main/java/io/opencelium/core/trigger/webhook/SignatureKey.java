package io.opencelium.core.trigger.webhook;

import java.util.Optional;

import io.opencelium.core.tenant.json.StoredJson;

record SignatureKey(String text) {

	static final int MIN_LENGTH = 16;

	static final int MAX_LENGTH = 256;

	SignatureKey {
		if (!isInTheLimits(text)) {
			// Without the text: the log can show the text of an exception.
			throw new IllegalArgumentException("The text of a signature key breaks a limit.");
		}
	}

	static SignatureKey make() {
		return new SignatureKey(RandomText.of32Bytes());
	}

	static Optional<SignatureKey> of(String text) {
		return isInTheLimits(text) ? Optional.of(new SignatureKey(text)) : Optional.empty();
	}

	private static boolean isInTheLimits(String text) {
		int length = text.codePointCount(0, text.length());
		return length >= MIN_LENGTH && length <= MAX_LENGTH && text.codePoints().noneMatch(Character::isISOControl)
				&& StoredJson.keepsText(text);
	}

	/// Without the text: a log line can show the text of a record.
	@Override
	public String toString() {
		return "SignatureKey[text=****]";
	}

}
