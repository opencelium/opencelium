package io.opencelium.core.workers.list;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/// The texts are fixed: a response must not repeat a value of the request.
enum WorkerError {

	WORKER_NOT_FOUND(HttpStatus.NOT_FOUND, "worker-not-found", "The worker list has no worker with this worker ID."),

	NAME_NOT_UNIQUE(HttpStatus.CONFLICT, "worker-name-not-unique", "Another worker of the list has the same name.");

	private static final String CODE_FIELD = "code";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	WorkerError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/// A problem detail is mutable, so each response gets its own.
	ResponseEntity<ProblemDetail> response() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
