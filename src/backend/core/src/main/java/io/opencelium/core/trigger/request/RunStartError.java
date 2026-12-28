package io.opencelium.core.trigger.request;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the start of a workflow. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response never
 * repeats a value of the request or of a stored document. Only the text for a full run queue also names a setting and its
 * limit, which are no secret.
 */
enum RunStartError {

	/**
	 * No workflow of the current tenant has the workflow key, or the OpenCelium user has no access to the workflow. The
	 * 2 cases give this same response, so that it does not show that the workflow exists.
	 */
	WORKFLOW_NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found", "No workflow of the OpenCelium user has this key."),

	/**
	 * The workflow has the choice {@code skip}, and another run of it waits or is open. Only a sender who can start the
	 * workflow gets this response, so it shows the other run to nobody without access to the workflow.
	 */
	RUN_SKIPPED(HttpStatus.CONFLICT, "run-skipped", "Another run of the workflow waits or is open, and the workflow has the"
			+ " choice skip for its second start."),

	/** The run queue has no space for a new run. {@link #responseWithLimit} adds the reached limit to the text. */
	TOO_MANY_WAITING(HttpStatus.TOO_MANY_REQUESTS, "too-many-waiting", "The run queue is full."),

	/**
	 * The start ended with an unexpected error. The text says nothing of the cause, because the text of an exception can
	 * hold a value of the database.
	 */
	START_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "start-failed", "The start of the workflow failed.");

	static final String CODE_FIELD = "code";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	RunStartError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** @return the response with a new problem detail: a problem detail is mutable, so no response shares one */
	ResponseEntity<ProblemDetail> response() {
		return responseWithText(detail);
	}

	/**
	 * The response with 1 more sentence for a limit of the waiting runs, so that an admin knows which setting to change.
	 *
	 * @param setting the setting key of the limit
	 * @param limit   the value of the setting
	 */
	ResponseEntity<ProblemDetail> responseWithLimit(String setting, int limit) {
		return responseWithText(detail + " The setting " + setting + " limits the waiting runs to " + limit + ".");
	}

	private ResponseEntity<ProblemDetail> responseWithText(String text) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, text);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
