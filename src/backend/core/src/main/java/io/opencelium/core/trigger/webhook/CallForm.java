package io.opencelium.core.trigger.webhook;

import java.util.Arrays;
import java.util.Optional;

/// The API and the stored webhooks hold these texts.
enum CallForm {

	LINK_AND_KEY("link-and-key"),

	LINK_ONLY("link-only");

	private final String text;

	CallForm(String text) {
		this.text = text;
	}

	static Optional<CallForm> of(String text) {
		return Arrays.stream(values()).filter(callForm -> callForm.text.equals(text)).findFirst();
	}

	String text() {
		return text;
	}

}
