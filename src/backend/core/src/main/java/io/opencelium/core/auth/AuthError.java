package io.opencelium.core.auth;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.user.PasswordRules;

/**
 * A wrong password or code at an endpoint with a session JWT gets 400 and not 401: there, 401 means that the session
 * JWT or its session is not valid any more.
 */
public enum AuthError {

	INVALID_CREDENTIALS("invalid-credentials", HttpStatus.UNAUTHORIZED, "The name or the password is not correct."),

	ACCESS_DENIED("access-denied", HttpStatus.FORBIDDEN, "The OpenCelium user has no permission for this request."),

	UNSUPPORTED_MEDIA_TYPE("unsupported-media-type", HttpStatus.UNSUPPORTED_MEDIA_TYPE,
			"This endpoint takes no multipart request."),

	BODY_TOO_LARGE("body-too-large", HttpStatus.CONTENT_TOO_LARGE,
			"The body of this endpoint must have at most " + AuthError.MAX_BODY_BYTES + " bytes."),

	USER_LOCKED("user-locked", HttpStatus.FORBIDDEN, "The OpenCelium user is locked."),

	LDAP_UNAVAILABLE("ldap-unavailable", HttpStatus.SERVICE_UNAVAILABLE,
			"No LDAP server answered. Try the login again later."),

	LDAP_BUSY("ldap-busy", HttpStatus.SERVICE_UNAVAILABLE,
			"Core still handles other LDAP logins. Try the login again later."),

	USERNAME_TAKEN("username-taken", HttpStatus.CONFLICT,
			"Another OpenCelium user has the username of the LDAP account as its username or its email."),

	EMAIL_TAKEN("email-taken", HttpStatus.CONFLICT, "Another OpenCelium user has the email of the LDAP account."),

	SESSION_ENDED("session-ended", HttpStatus.UNAUTHORIZED, "The session ended. Log in again."),

	BAD_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a username and a password of at most " + AuthError.MAX_LENGTH
					+ " characters each."),

	INVALID_LOGIN_VERIFIER("invalid-login-verifier", HttpStatus.UNAUTHORIZED,
			"The login verifier is not the one of the login that started the login code."),

	BAD_EXCHANGE("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a login verifier of 43 to 128 characters: letters, digits, '-', '.', '_' and"
					+ " '~'."),

	TOTP_NOT_AVAILABLE("totp-not-available", HttpStatus.CONFLICT, "TOTP is not available for this OpenCelium user."),

	TOTP_ON("totp-on", HttpStatus.CONFLICT, "TOTP is on for this OpenCelium user."),

	NO_TOTP_SETUP("no-totp-setup", HttpStatus.CONFLICT, "The OpenCelium user has no TOTP setup to confirm."),

	INVALID_TOTP_CODE("invalid-totp-code", HttpStatus.BAD_REQUEST, "The TOTP code is not correct."),

	BAD_TOTP_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a TOTP code of at most " + AuthError.MAX_LENGTH + " characters."),

	INVALID_TOTP_LOGIN_CODE("invalid-totp-code", HttpStatus.UNAUTHORIZED, "The TOTP code is not correct."),

	TOTP_BLOCKED("totp-blocked", HttpStatus.TOO_MANY_REQUESTS,
			"Too many wrong codes. The OpenCelium user cannot use a code for a while."),

	TOTP_CHALLENGE_ENDED("totp-challenge-ended", HttpStatus.UNAUTHORIZED, "The TOTP challenge ended. Log in again."),

	BAD_TOTP_LOGIN_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a TOTP challenge and a TOTP code of at most " + AuthError.MAX_LENGTH
					+ " characters each."),

	TOTP_OFF("totp-off", HttpStatus.CONFLICT, "TOTP is off for this OpenCelium user."),

	INVALID_DISABLE_CREDENTIALS("invalid-credentials", HttpStatus.BAD_REQUEST,
			"The password or the code is not correct."),

	BAD_DISABLE_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a password and a code of at most " + AuthError.MAX_LENGTH
					+ " characters each."),

	INVALID_CURRENT_PASSWORD("invalid-credentials", HttpStatus.BAD_REQUEST, "The current password is not correct."),

	INVALID_PASSWORD("invalid-password", HttpStatus.BAD_REQUEST,
			"The new password must have " + PasswordRules.MIN_CHARACTERS + " characters or more, and at most "
					+ PasswordRules.MAX_UTF8_BYTES + " bytes in UTF-8."),

	INVALID_EMAIL("invalid-email", HttpStatus.BAD_REQUEST,
			"The email must have 1 '@' with a character before it and after it, and no whitespace and no control"
					+ " character."),

	NOT_LOCAL_USER("not-local-user", HttpStatus.CONFLICT,
			"Core does not keep the password and the email of this OpenCelium user, so it cannot change them."),

	OWN_EMAIL_TAKEN("email-taken", HttpStatus.CONFLICT,
			"Another OpenCelium user has this email as its email or as its username."),

	BAD_OWN_PASSWORD_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a current password and a new password of at most " + AuthError.MAX_LENGTH
					+ " characters each."),

	BAD_OWN_EMAIL_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a current password of at most " + AuthError.MAX_LENGTH
					+ " characters and an email.");

	public static final int MAX_LENGTH = 256;

	/** Must have room for 2 values of {@link #MAX_LENGTH} characters, each character with a JSON escape of 6 bytes. */
	public static final int MAX_BODY_BYTES = 8 * 1024;

	static final String CODE_FIELD = "code";

	public static final String KEYS_FIELD = "keys";

	private final String code;

	private final HttpStatus status;

	private final String detail;

	AuthError(String code, HttpStatus status, String detail) {
		this.code = code;
		this.status = status;
		this.detail = detail;
	}

	public String code() {
		return code;
	}

	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	/** A new object at each call, because a problem detail is mutable. */
	public ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
