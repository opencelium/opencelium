package io.opencelium.core.variables.shared;

/** The rule that a field of the body of a request to a global variable breaks. */
public enum FieldProblem {

	/** A global variable has no field with the name. */
	UNKNOWN_FIELD,

	/** A necessary field is not in the body. */
	MISSING_FIELD,

	/** The JSON type of the value is not the type of the field. */
	WRONG_TYPE,

	/** The value is outside the limits of the field: a length, the levels, or the digits or the exponent of a number. */
	OUTSIDE_LIMITS,

	/** A key has a control character that the database does not keep. */
	CONTROL_CHARACTER,

	/** The text does not have the form of the field. */
	WRONG_FORM

}
