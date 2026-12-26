package io.opencelium.core.workflow.shared;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the workflow endpoints. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response
 * never repeats a value of the body: a value can be a credential. The error {@code invalid-workflow} has the 2 more
 * fields {@value #ERRORS_FIELD} and {@value #WARNINGS_FIELD}, which name the parts of the workflow and never a value. The 1
 * exception is a syntax error in a script, whose message can repeat a word of the code for its sender.
 * The errors {@code invalid-patch} and {@code patch-failed} have the 1 more field {@value #OPERATION_FIELD}.
 */
public enum WorkflowError {

	/**
	 * The body, or the JSON text of the workflow after a JSON Patch, is larger than {@value WorkflowBody#MAX_BYTES} bytes.
	 * Or the workflow is too large for the database, which needs more bytes than the JSON text for some values, for
	 * example for a long list of small numbers.
	 */
	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body and the JSON text of the workflow must each have at most " + WorkflowBody.MAX_BYTES + " bytes, and"
					+ " the workflow must not be too large for the database."),

	/**
	 * The strict reader refuses the body: it is not JSON, it is another JSON value than 1 object, it is empty, it has
	 * text after the object, or an object in it repeats a key.
	 */
	INVALID_WORKFLOW_BODY(HttpStatus.BAD_REQUEST, "invalid-workflow-body",
			"The body of a workflow must be exactly 1 JSON object that core can read, and no object in it can have the"
					+ " same key 2 times."),

	/** The workflow has an error. The field {@value #ERRORS_FIELD} names each error, 100 or less. */
	INVALID_WORKFLOW(HttpStatus.BAD_REQUEST, "invalid-workflow",
			"The workflow has an error. The field errors names each error, and the field warnings each warning."),

	/** The strict reader refuses the body of a JSON Patch, for the reasons of a workflow: it is not exactly 1 JSON array. */
	INVALID_PATCH_BODY(HttpStatus.BAD_REQUEST, "invalid-patch-body",
			"The body of a JSON Patch must be exactly 1 JSON array that core can read, and no object in it can have the"
					+ " same key 2 times."),

	/**
	 * The JSON Patch is incorrect for each workflow: it has too many operations, or an operation has a wrong form. The
	 * field {@value #OPERATION_FIELD} names the first incorrect operation. The workflow is not changed.
	 */
	INVALID_PATCH(HttpStatus.BAD_REQUEST, "invalid-patch",
			"The JSON Patch has an incorrect operation, or it has too many operations. The field operation is the index of"
					+ " the operation, from 0."),

	/**
	 * An operation of a correct JSON Patch does not agree with the workflow, for example a test with another value. The
	 * field {@value #OPERATION_FIELD} names the first one. The workflow is not changed.
	 */
	PATCH_FAILED(HttpStatus.CONFLICT, "patch-failed",
			"An operation of the JSON Patch does not agree with the workflow, so core kept no change. The field operation"
					+ " is the index of the operation, from 0."),

	/** The media type of the body is not the one of the endpoint. */
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be a workflow with the media type application/json, or for a PATCH request a JSON Patch with"
					+ " the media type " + BodyReader.JSON_PATCH + "."),

	/**
	 * No workflow of the current tenant has the workflow key, or the OpenCelium user has no access to the workflow. The
	 * 2 cases give this same response, so that it does not show that the workflow exists.
	 */
	NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found", "No workflow of the OpenCelium user has this key."),

	/** The owner of the workflow has another workflow with the workflow name. The comparison is not case-sensitive. */
	NAME_IN_USE(HttpStatus.CONFLICT, "workflow-name-in-use",
			"The owner has another workflow with this workflow name. The comparison is not case-sensitive."),

	/** A change has no header {@code If-Match}, or the header is {@code *}. */
	REVISION_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "revision-required",
			"A change needs the header If-Match with the revision number that the HTTP client read, for example \"3\"."
					+ " The value * is not permitted. Read the workflow to get its revision number."),

	/**
	 * The header {@code If-Match} of a change is not the revision number of the workflow: another revision number, a weak
	 * entity tag, or an entity tag that is no revision number. Another write changed the workflow, or the header is
	 * wrong. Also when the workflow got a new owner during the change, which keeps the revision number. The workflow is
	 * not changed.
	 */
	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the workflow. Read the workflow again."),

	/**
	 * Core still handles another workflow request of the OpenCelium user, and it did not end in time, or too many requests
	 * of the user wait already. Core kept nothing, and the same request can succeed later.
	 */
	WORKFLOWS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "workflows-busy",
			"Core still works on another workflow request of this user. Core kept nothing. Try again later."),

	/**
	 * Core examines the code of only a few scripts at the same time, and the scripts of the request waited for a free place
	 * longer than the limit. Core kept nothing, and the same request can succeed later.
	 */
	SCRIPTS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "scripts-busy",
			"Core is busy with the scripts of other requests and did not examine the scripts of this workflow in time. Core"
					+ " kept nothing. Try again later."),

	/**
	 * The check ended with an unexpected error. The text says nothing of the cause, because the text of an exception
	 * can hold a value of the body.
	 */
	CHECK_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "check-failed", "The check of the workflow failed."),

	/** The make ended with an unexpected error. The text says nothing of the cause, as for a check that failed. */
	MAKE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "make-failed", "The make of the workflow failed."),

	/**
	 * The change ended with an unexpected error. The text says nothing of the cause, as for a check that failed. The
	 * change can be kept or not, so the HTTP client reads the workflow again.
	 */
	CHANGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "change-failed",
			"The change of the workflow failed. Read the workflow again to see whether core kept the change."),

	/** The read ended with an unexpected error. The text says nothing of the cause, as for a check that failed. */
	READ_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "read-failed", "The read of the workflow failed.");

	/** The text of {@link #WORKFLOWS_BUSY} for the API documentation. */
	public static final String BUSY_TEXT = "workflows-busy: core handles only 1 workflow request at a time for each"
			+ " OpenCelium user: a list, a read, a check, a make or a change. This request waited 5 seconds for the end of"
			+ " another one, or too many requests of the user wait already. Core keeps nothing. Try again later.";

	static final String CODE_FIELD = "code";

	static final String ERRORS_FIELD = "errors";

	static final String WARNINGS_FIELD = "warnings";

	static final String OPERATION_FIELD = "operation";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	WorkflowError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** The response with a new problem detail: a problem detail is mutable, so no response shares one. */
	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	/**
	 * The response as {@link #response()} gives it, with the more fields {@value #ERRORS_FIELD} and
	 * {@value #WARNINGS_FIELD}.
	 *
	 * @param check the errors and the warnings of the workflow
	 */
	public ResponseEntity<ProblemDetail> responseWith(CheckResponse check) {
		ProblemDetail problem = problem();
		problem.setProperty(ERRORS_FIELD, check.errors());
		problem.setProperty(WARNINGS_FIELD, check.warnings());
		return ResponseEntity.status(status).body(problem);
	}

	/**
	 * The response as {@link #response()} gives it, with the more field {@value #OPERATION_FIELD}.
	 *
	 * @param operation the index of the operation in the JSON Patch that has the error, from 0
	 */
	public ResponseEntity<ProblemDetail> responseWithOperation(int operation) {
		ProblemDetail problem = problem();
		problem.setProperty(OPERATION_FIELD, operation);
		return ResponseEntity.status(status).body(problem);
	}

	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
