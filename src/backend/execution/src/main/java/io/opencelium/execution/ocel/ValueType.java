package io.opencelium.execution.ocel;

import java.util.List;
import java.util.Map;

/** The types of a JSON value of a run. The message of an error names the type and never the value. */
enum ValueType {

	TEXT("text", "a text"),

	NUMBER("number", "a number"),

	BOOLEAN("boolean", "a boolean"),

	LIST("list", "a list"),

	OBJECT("object", "an object"),

	NULL("null", "`null`");

	/** The name of the type in an expression, which the function {@code type} gives. */
	private final String text;

	/** The type in a sentence. */
	private final String description;

	ValueType(String text, String description) {
		this.text = text;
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

	/** @return the name of the type in an expression */
	String text() {
		return text;
	}

	/** @return the type in the sentence of an error */
	String description() {
		return description;
	}

}
