package io.opencelium.core.connector.values;

/** The value rule that an item breaks. */
public enum ValueProblem {

	/** The body gives a value for a name that is no item of the invoker. */
	UNKNOWN_ITEM,

	/** The body gives a value for a private item. */
	PRIVATE_ITEM,

	/** The value is no text: a number, a boolean, {@code null}, a JSON object or a JSON array. */
	NOT_TEXT,

	/** The value has no character. */
	EMPTY_VALUE,

	/** The value of a protected item is the mask {@code ****}. */
	MASK_VALUE,

	/** A required item has no value and no default value. A value that is no text is {@link #NOT_TEXT} only. */
	MISSING_VALUE

}
