package io.opencelium.core.trigger.webhook;

import java.util.Arrays;
import java.util.Optional;

/// The API and the stored webhooks hold these texts.
public enum ParameterPlace {

	BODY("body"),

	QUERY("query");

	private final String text;

	ParameterPlace(String text) {
		this.text = text;
	}

	static Optional<ParameterPlace> of(String text) {
		return Arrays.stream(values()).filter(place -> place.text.equals(text)).findFirst();
	}

	public String text() {
		return text;
	}

}
