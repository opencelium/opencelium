package io.opencelium.core.trigger;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the start of a workflow. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response never
 * repeats a value of the request or of the database.
 */
enum RunStartError {

	/**
	 * No workflow of the current tenant has the workflow key, or the OpenCelium user has no access to the workflow. The
	 * 2 cases give this same response, so that it does not show that the workflow exists.
	 */
	WORKFLOW_NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found", "No workflow of the OpenCelium user has this key."),

	/**
	 * Core does only a few starts at the same time, and this start waited for a free place longer than the limit. Core
	 * kept no run record, and the same request can succeed later.
	 */
	STARTS_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "starts-busy",
			"Core is busy with other starts and did not start the workflow in time. Core kept no run record. Try again"
					+ " later."),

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
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
