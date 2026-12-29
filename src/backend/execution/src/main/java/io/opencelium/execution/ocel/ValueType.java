package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Map;

enum ValueType {

	TEXT("text", "a text"),

	NUMBER("number", "a number"),

	BOOLEAN("boolean", "a boolean"),

	LIST("list", "a list"),

	OBJECT("object", "an object"),

	NULL("null", "`null`");

	/** The function {@code type} gives it, and stored expressions compare it, so it must not change. */
	private final String text;

	private final String description;

	ValueType(String text, String description) {
		this.text = text;
		this.description = description;
	}

	static ValueType of(Object value) {
		return switch (value) {
			case null -> NULL;
			case String _ -> TEXT;
			case Number _ -> NUMBER;
			case Boolean _ -> BOOLEAN;
			case List<?> _ -> LIST;
			case Map<?, ?> _ -> OBJECT;
			default -> throw new IllegalStateException("The run gave an object that is no JSON value.");
		};
	}

	String text() {
		return text;
	}

	String description() {
		return description;
	}

}
