package io.opencelium.core.monitoring.record;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** The texts are fixed: a response must not repeat a value of the request or of the database. */
enum RunReadError {

	/** Also for no access and for a deleted workflow: the response must not show that the run exists. */
	NOT_FOUND(HttpStatus.NOT_FOUND, "run-not-found", "No run of a workflow of the OpenCelium user has this run ID."),

	READ_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "read-failed", "The read of the run failed.");

	static final String CODE_FIELD = "code";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	RunReadError(HttpStatus status, String code, String detail) {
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
