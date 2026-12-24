package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Map;

/** The types of a JSON value of a run. The message of an error names the type and never the value. */
enum ValueType {

	TEXT("a text"),

	NUMBER("a number"),

	BOOLEAN("a boolean"),

	LIST("a list"),

	OBJECT("an object"),

	NULL("`null`");

	/** The type in a sentence. */
	private final String description;

	ValueType(String description) {
		this.description = description;
	}

	/** @param value a JSON value as {@link ValueAnswer.Value} describes it */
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

	String description() {
		return description;
	}

}
