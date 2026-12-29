package io.opencelium.core.share;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * The errors of a refused change of 1 ACL entry, the same for each resource with an ACL. The text of an error is fixed,
 * so a response never repeats the username or the email of the request.
 */
public enum ShareError {

	INVALID_ACCESS_REQUEST(HttpStatus.BAD_REQUEST, "invalid-access-request",
			"The body of an access change must be {\"user\": \"<username or email>\", \"level\": \"<level>\"} or"
					+ " {\"everyone\": true, \"level\": \"<level>\"}. The level is an access level of the resource or"
					+ " none, and admin is for a user only."),

	UNKNOWN_USER(HttpStatus.BAD_REQUEST, "unknown-user",
			"No OpenCelium user of the tenant has this username or this email."),

	AMBIGUOUS_USER(HttpStatus.BAD_REQUEST, "ambiguous-user",
			"This text is the username of 1 OpenCelium user and the email of another."),

	OWNER_ACCESS_ENTRY(HttpStatus.BAD_REQUEST, "owner-access-entry",
			"The owner has the access level admin. No ACL entry changes it.");

	public static final String CODE_FIELD = "code";

	private final HttpStatus status;

	private final String code;

	private final String detail;

	ShareError(HttpStatus status, String code, String detail) {
		this.status = status;
		this.code = code;
		this.detail = detail;
	}

	/** Each response has its own problem detail, because a problem detail is mutable. */
	public ResponseEntity<ProblemDetail> response() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return ResponseEntity.status(status).body(problem);
	}

}
