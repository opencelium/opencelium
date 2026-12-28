package io.opencelium.core.trigger.request;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the stop of a run. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response never
 * repeats a value of the request or of the database.
 */
enum RunStopError {

	/**
	 * No run record of the current tenant has the run ID, the OpenCelium user has no access to the workflow of the run, or
	 * the workflow is deleted. The 3 cases give this same response, so that it does not show that the run exists.
	 */
	RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "run-not-found",
			"No run of a workflow of the OpenCelium user has this run ID."),

	/** The run ended before the stop, so nothing changed. */
	RUN_ENDED(HttpStatus.CONFLICT, "run-ended", "The run ended before the stop."),

	/**
	 * The stop ended with an unexpected error. The text says nothing of the cause, because the text of an exception can hold
	 * a value of the database.
	 */
	STOP_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "stop-failed", "The stop of the run failed.");

	static final String CODE_FIELD = "code";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	RunStopError(HttpStatus status, String code, String detail) {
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
