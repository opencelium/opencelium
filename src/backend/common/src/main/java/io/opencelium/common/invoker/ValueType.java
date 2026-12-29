package io.opencelium.common.invoker;

import java.util.Locale;
import java.util.Optional;

/**
 * The type of a value in an invoker file: 1 of the 6 types of JSON. The type is optional in a file; a value without a
 * type is a text.
 */
public enum ValueType {

	/** A text. */
	STRING,

	/** A whole number. */
	INTEGER,

	/** A number with or without a fraction. */
	NUMBER,

	/** {@code true} or {@code false}. */
	BOOLEAN,

	/** An object with child fields. */
	OBJECT,

	/** An array with the shape of its elements. */
	ARRAY;

	/** @return the type with the name; empty when no type has this name */
	public static Optional<ValueType> of(String typeName) {
		for (ValueType type : values()) {
			if (type.typeName().equals(typeName)) {
				return Optional.of(type);
			}
		}
		return Optional.empty();
	}

	public String typeName() {
		return name().toLowerCase(Locale.ROOT);
	}

}
