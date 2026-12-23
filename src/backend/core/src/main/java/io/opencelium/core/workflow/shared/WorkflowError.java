package io.opencelium.core.workflow.shared;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the workflow endpoints. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response
 * never repeats a value of the body: a value can be a credential. The error {@code invalid-workflow} has the 2 more
 * fields {@value #ERRORS_FIELD} and {@value #WARNINGS_FIELD}, which name the parts of the workflow and never a value.
 */
public enum WorkflowError {

	/**
	 * The body is larger than {@value WorkflowBody#MAX_BYTES} bytes, or the workflow is too large for the database,
	 * which needs more bytes than the JSON text for some values, for example for a long list of small numbers.
	 */
	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body of a workflow must have at most " + WorkflowBody.MAX_BYTES + " bytes, and the workflow must not be"
					+ " too large for the database."),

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

	/** The media type of the body is not {@code application/json}. */
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be a workflow in JSON with the media type application/json."),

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
	 * wrong. The workflow is not changed.
	 */
	REVISION_MISMATCH(HttpStatus.PRECONDITION_FAILED, "revision-mismatch",
			"The header If-Match is not the revision number of the workflow. Read the workflow again."),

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

	static final String CODE_FIELD = "code";

	static final String ERRORS_FIELD = "errors";

	static final String WARNINGS_FIELD = "warnings";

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

	private ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
