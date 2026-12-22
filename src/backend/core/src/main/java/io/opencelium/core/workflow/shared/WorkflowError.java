package io.opencelium.core.workflow.shared;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the workflow endpoints. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response
 * never repeats a value of the body: a value can be a credential.
 */
public enum WorkflowError {

	/** The body is larger than {@value WorkflowBody#MAX_BYTES} bytes. */
	BODY_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "body-too-large",
			"The body of a workflow must have at most " + WorkflowBody.MAX_BYTES + " bytes."),

	/**
	 * The strict reader refuses the body: it is not JSON, it is another JSON value than 1 object, it is empty, it has
	 * text after the object, or an object in it repeats a key.
	 */
	INVALID_WORKFLOW_BODY(HttpStatus.BAD_REQUEST, "invalid-workflow-body",
			"The body of a workflow must be exactly 1 JSON object that core can read, and no object in it can have the"
					+ " same key 2 times."),

	/** The media type of the body is not {@code application/json}. */
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be a workflow in JSON with the media type application/json."),

	/**
	 * The check ended with an unexpected error. The text says nothing of the cause, because the text of an exception
	 * can hold a value of the body.
	 */
	CHECK_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "check-failed", "The check of the workflow failed.");

	static final String CODE_FIELD = "code";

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
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
