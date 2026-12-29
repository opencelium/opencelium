package io.opencelium.core.trigger.request;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The texts are fixed, except for a setting and its limit: a response must not repeat a value of the request or of a
 * stored document.
 */
enum RunStartError {

	/** The same response for an unknown workflow key and for no access: it must not show that the workflow exists. */
	WORKFLOW_NOT_FOUND(HttpStatus.NOT_FOUND, "workflow-not-found", "No workflow of the OpenCelium user has this key."),

	RUN_SKIPPED(HttpStatus.CONFLICT, "run-skipped", "Another run of the workflow waits or is open, and the workflow has the"
			+ " choice skip for its second start."),

	TOO_MANY_WAITING(HttpStatus.TOO_MANY_REQUESTS, "too-many-waiting", "The run queue is full."),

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

	ResponseEntity<ProblemDetail> response() {
		return responseWithText(detail);
	}

	ResponseEntity<ProblemDetail> responseWithLimit(String setting, int limit) {
		return responseWithText(detail + " The setting " + setting + " limits the waiting runs to " + limit + ".");
	}

	/** A problem detail is mutable, so each response gets its own. */
	private ResponseEntity<ProblemDetail> responseWithText(String text) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, text);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
