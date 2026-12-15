package io.opencelium.core.connector.store;

/** The rule of the body table that a field of the body of a make breaks. */
enum FieldProblem {

	/** The body table has no field with the name. */
	UNKNOWN_FIELD,

	/** A necessary field is not in the body. */
	MISSING_FIELD,

	/** The JSON type of the value is not the type of the field. */
	WRONG_TYPE,

	/** The value is outside the limits of the field: a length or a number. */
	OUTSIDE_LIMITS,

	/** The connector name has a control character. */
	CONTROL_CHARACTER

}
