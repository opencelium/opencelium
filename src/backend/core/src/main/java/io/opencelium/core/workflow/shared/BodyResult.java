package io.opencelium.core.workflow.shared;

/** The result of the read of the body of a request with a workflow. */
public sealed interface BodyResult {

	/**
	 * The body is 1 JSON object in the size limit.
	 *
	 * @param body the fields of the body, not examined yet
	 */
	record Read(WorkflowBody body) implements BodyResult {

	}

	/**
	 * Core does not read the body.
	 *
	 * @param error the error that the response gives
	 */
	record Refused(WorkflowError error) implements BodyResult {

	}

}
