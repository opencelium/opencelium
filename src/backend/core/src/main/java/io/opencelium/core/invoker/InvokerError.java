package io.opencelium.core.invoker;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The error responses of the invoker endpoints. Each has the problem-details form of RFC 9457 with the extra field
 * {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of an error is fixed, so a response
 * never repeats a value of the file: a value can be a credential. A file with errors is not an error response; it gets
 * the check result at the check, and its item at the upload.
 */
enum InvokerError {

	/** The body is larger than the limit of the setting {@value InvokerConfig#MAX_SIZE_MB}. */
	INVOKER_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "invoker-too-large",
			"The invoker file is larger than the limit of the setting " + InvokerConfig.MAX_SIZE_MB + "."),

	/** The media type of the body is not {@code application/xml} or {@code text/xml}. */
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type",
			"The body must be an XML file with the media type application/xml or text/xml."),

	/** The check ended with an unexpected error. */
	CHECK_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "check-failed", "The check of the invoker file failed."),

	/**
	 * No invoker of the OpenCelium user has the invoker key. An invoker key that no invoker has and the key of the
	 * invoker of another owner give this same response, so that the response does not show that the invoker exists.
	 */
	INVOKER_NOT_FOUND(HttpStatus.NOT_FOUND, "invoker-not-found", "No invoker of the OpenCelium user has this key."),

	/** The upload ended with an unexpected error. */
	UPLOAD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "upload-failed", "The upload of the invoker files failed.");

	static final String CODE_FIELD = "code";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	InvokerError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** The response with a new problem detail: a problem detail is mutable, so no response shares one. */
	ResponseEntity<ProblemDetail> response() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
