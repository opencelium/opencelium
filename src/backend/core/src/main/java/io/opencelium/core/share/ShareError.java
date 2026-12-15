package io.opencelium.core.share;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The errors of a refused change of 1 ACL entry, the same for each resource with an ACL. Each has the problem-details
 * form of RFC 9457 with the extra field {@value #CODE_FIELD}: the HTTP client reads the code, not the text. The text of
 * an error is fixed, so a response never repeats the username or the email of the request.
 */
public enum ShareError {

	/**
	 * The body is not 1 JSON object with only the field {@code user} or only the field {@code everyone}, and the field
	 * {@code level}; the user is empty, the access level is no access level of the resource and not {@code none}, or the
	 * access level for {@code everyone} is {@code admin}.
	 */
	INVALID_ACCESS_REQUEST(HttpStatus.BAD_REQUEST, "invalid-access-request",
			"The body of an access change must be {\"user\": \"<username or email>\", \"level\": \"<level>\"} or"
					+ " {\"everyone\": true, \"level\": \"<level>\"}. The level is an access level of the resource or"
					+ " none, and admin is for a user only."),

	/**
	 * No OpenCelium user of the tenant has the text of an ACL entry as its username or its email. The text is the same
	 * for each text, so that it does not repeat the text of the request.
	 */
	UNKNOWN_USER(HttpStatus.BAD_REQUEST, "unknown-user",
			"No OpenCelium user of the tenant has this username or this email."),

	/**
	 * The text of an ACL entry is the username of 1 OpenCelium user and the email of another, so core cannot tell which
	 * of the 2 the request means.
	 */
	AMBIGUOUS_USER(HttpStatus.BAD_REQUEST, "ambiguous-user",
			"This text is the username of 1 OpenCelium user and the email of another."),

	/** The ACL entry names the owner of the resource, who has the access level admin that no ACL entry changes. */
	OWNER_ACCESS_ENTRY(HttpStatus.BAD_REQUEST, "owner-access-entry",
			"The owner has the access level admin. No ACL entry changes it.");

	/** The field of the error body with the error code. */
	public static final String CODE_FIELD = "code";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	ShareError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** @return the response with a new problem detail: a problem detail is mutable, so no response shares one */
	public ResponseEntity<ProblemDetail> response() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
