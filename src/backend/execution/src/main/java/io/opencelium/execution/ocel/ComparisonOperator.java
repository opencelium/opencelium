package io.opencelium.execution.ocel;

/** The operators that compare 2 values, or that search for 1 value in the other. */
public enum ComparisonOperator {

	/** {@code ==} */
	EQUAL,

	/** {@code !=} */
	NOT_EQUAL,

	/** {@code <} */
	LESS,

	/** {@code <=} */
	LESS_OR_EQUAL,

	/** {@code >} */
	GREATER,

	/** {@code >=} */
	GREATER_OR_EQUAL,

	/** {@code contains}: the left value has the right value as an element, as a part of its text or as a field name. */
	CONTAINS,

	/** {@code startsWith} */
	STARTS_WITH,

	/** {@code endsWith} */
	ENDS_WITH,

	/** {@code like}: the right value is a text in which {@code *} is each text or none. */
	LIKE,

	/** {@code in}: the right value is a list with the left value. */
	IN

}
