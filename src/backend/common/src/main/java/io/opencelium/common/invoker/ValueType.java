package io.opencelium.common.invoker;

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
	ARRAY

}
