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

	/**
	 * @param typeName the name of a type in an invoker file, for example {@code integer}
	 * @return the type with the name; empty when no type has this name
	 */
	public static Optional<ValueType> of(String typeName) {
		for (ValueType type : values()) {
			if (type.typeName().equals(typeName)) {
				return Optional.of(type);
			}
		}
		return Optional.empty();
	}

	/** @return the name of the type in the invoker file and in the JSON form, in lower case: {@code integer} */
	public String typeName() {
		return name().toLowerCase(Locale.ROOT);
	}

}
