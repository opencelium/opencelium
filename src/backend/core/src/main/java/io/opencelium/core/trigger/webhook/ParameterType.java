package io.opencelium.core.trigger.webhook;

import java.util.Arrays;
import java.util.Optional;

/// The API and the stored webhooks hold these texts.
public enum ParameterType {

	TEXT("text"),

	NUMBER("number"),

	BOOLEAN("boolean"),

	OBJECT("object"),

	ARRAY("array");

	private final String text;

	ParameterType(String text) {
		this.text = text;
	}

	static Optional<ParameterType> of(String text) {
		return Arrays.stream(values()).filter(type -> type.text.equals(text)).findFirst();
	}

	String text() {
		return text;
	}

}
