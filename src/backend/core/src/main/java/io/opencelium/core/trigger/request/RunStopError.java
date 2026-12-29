package io.opencelium.core.trigger.request;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** The texts are fixed: a response must not repeat a value of the request or of a stored document. */
enum RunStopError {

	/**
	 * The same response for an unknown run ID, for no access to the workflow and for a deleted workflow: it must not
	 * show that the run exists.
	 */
	RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "run-not-found",
			"No run of a workflow of the OpenCelium user has this run ID."),

	RUN_ENDED(HttpStatus.CONFLICT, "run-ended", "The run ended before the stop."),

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

	/** A problem detail is mutable, so each response gets its own. */
	ResponseEntity<ProblemDetail> response() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
