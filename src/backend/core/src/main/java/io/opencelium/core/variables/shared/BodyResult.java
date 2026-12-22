package io.opencelium.core.variables.shared;

/** The result of the read of the body of a request to a global variable. */
public sealed interface BodyResult {

	/**
	 * The body is 1 JSON object in the size limit.
	 *
	 * @param body the fields of the body, not examined yet
	 */
	record Read(GlobalVariableBody body) implements BodyResult {

	}

	/**
	 * Core does not read the body.
	 *
	 * @param error the error that the response gives
	 */
	record Refused(GlobalVariableError error) implements BodyResult {

	}

}
