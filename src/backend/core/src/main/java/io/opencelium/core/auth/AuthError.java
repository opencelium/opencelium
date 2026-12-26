package io.opencelium.core.auth;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.user.PasswordRules;

/**
 * The error responses of the authentication endpoints, and the response to a refused permission for each endpoint.
 * Each has the problem-details form of RFC 9457 with the extra field {@value #CODE_FIELD}: the HTTP client reads the
 * code, not the text. The text of an error is fixed, so a response never repeats a value of the request.
 */
public enum AuthError {

	/** A wrong name or a wrong password, and each login of a deployment mode without a login strategy for it. */
	INVALID_CREDENTIALS("invalid-credentials", HttpStatus.UNAUTHORIZED, "The name or the password is not correct."),

	/**
	 * A request that a permission rule of the access control refuses. The access-denied handler of the main chain
	 * writes it for each endpoint, because the rule refuses the request before the code of the endpoint runs. The
	 * refusal of a request on a list of resources adds the field {@value #KEYS_FIELD} with the key of each refused
	 * resource.
	 */
	ACCESS_DENIED("access-denied", HttpStatus.FORBIDDEN, "The OpenCelium user has no permission for this request."),

	/**
	 * A multipart request to an endpoint that is no {@link UploadEndpoint}. The security filter chains refuse it before
	 * anything reads the request, because the servlet container keeps a whole multipart body in memory.
	 */
	UNSUPPORTED_MEDIA_TYPE("unsupported-media-type", HttpStatus.UNSUPPORTED_MEDIA_TYPE,
			"This endpoint takes no multipart request."),

	/**
	 * A body above {@value #MAX_BODY_BYTES} bytes to an endpoint that needs no session JWT. The main chain refuses it
	 * before the endpoint reads the body, because a caller without a token must not make core read a large body into
	 * memory. An endpoint with a session JWT or a login code answers such a JSON body with its own error of a body that
	 * is not valid.
	 */
	BODY_TOO_LARGE("body-too-large", HttpStatus.CONTENT_TOO_LARGE,
			"The body of this endpoint must have at most " + AuthError.MAX_BODY_BYTES + " bytes."),

	/**
	 * A locked OpenCelium user with the correct password. At the end of a login with a TOTP challenge, a locked user gets
	 * it only with a correct TOTP code that core did not accept before. A locked user that changes its own password or
	 * email gets it before core compares the current password.
	 */
	USER_LOCKED("user-locked", HttpStatus.FORBIDDEN, "The OpenCelium user is locked."),

	/**
	 * An LDAP login that no LDAP server answers. The login can succeed later, so it is not the error of a wrong name or
	 * password. The text is fixed: the response shows no server URL.
	 */
	LDAP_UNAVAILABLE("ldap-unavailable", HttpStatus.SERVICE_UNAVAILABLE,
			"No LDAP server answered. Try the login again later."),

	/**
	 * An LDAP login that got no place, because other LDAP logins still wait for the LDAP servers. Core sent no request for
	 * it, and the same login can succeed later.
	 */
	LDAP_BUSY("ldap-busy", HttpStatus.SERVICE_UNAVAILABLE,
			"Core still handles other LDAP logins. Try the login again later."),

	/**
	 * A first LDAP login with the correct LDAP password, whose new OpenCelium user would get a username that another
	 * OpenCelium user has as its username or its email. Core makes no user, so the login name stays with its owner. The
	 * text names no username.
	 */
	USERNAME_TAKEN("username-taken", HttpStatus.CONFLICT,
			"Another OpenCelium user has the username of the LDAP account as its username or its email."),

	/**
	 * A first LDAP login with the correct LDAP password, whose new OpenCelium user would get the email of another
	 * OpenCelium user. Core makes no user, so the email stays with its owner. The text names no email.
	 */
	EMAIL_TAKEN("email-taken", HttpStatus.CONFLICT, "Another OpenCelium user has the email of the LDAP account."),

	/**
	 * A refresh of a session that does not exist any more: it reached its end, the user logged out, an old refresh
	 * token came again, or the user is locked or deleted. Also an exchange of a login code that was used already, or
	 * for a user that is locked or deleted, and a request for the current user, a start of the TOTP setup, a
	 * confirmation of it, an end of TOTP, or a change of the own password or email whose user is deleted. The HTTP
	 * client logs in again.
	 */
	SESSION_ENDED("session-ended", HttpStatus.UNAUTHORIZED, "The session ended. Log in again."),

	/**
	 * A login body that is not JSON, that lacks a field, or that has a field that is too long. A multipart body and a
	 * body above {@value #MAX_BODY_BYTES} bytes never reach the login: the security chain refuses them first with
	 * {@link #UNSUPPORTED_MEDIA_TYPE} and {@link #BODY_TOO_LARGE}.
	 */
	BAD_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a username and a password of at most " + AuthError.MAX_LENGTH
					+ " characters each."),

	/**
	 * An exchange of a login code with a login verifier whose hash is not the hash that the login code holds. The
	 * login code stays valid.
	 */
	INVALID_LOGIN_VERIFIER("invalid-login-verifier", HttpStatus.UNAUTHORIZED,
			"The login verifier is not the one of the login that started the login code."),

	/**
	 * An exchange body that is not JSON, a JSON body above {@value #MAX_BODY_BYTES} bytes, or a body that lacks the
	 * login verifier or whose login verifier has another form than 43 to 128 characters of letters, digits, {@code -},
	 * {@code .}, {@code _} and {@code ~}.
	 */
	BAD_EXCHANGE("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a login verifier of 43 to 128 characters: letters, digits, '-', '.', '_' and"
					+ " '~'."),

	/**
	 * A start of the TOTP setup for an OpenCelium user that cannot have TOTP: a user with an OIDC link, a user without a
	 * password in core, for example an LDAP user, and each user in the cloud mode, where the Service Portal gives the
	 * second factor. Also each end of a login with a TOTP challenge in the cloud mode.
	 */
	TOTP_NOT_AVAILABLE("totp-not-available", HttpStatus.CONFLICT, "TOTP is not available for this OpenCelium user."),

	/** A start of the TOTP setup for an OpenCelium user that has TOTP on: the TOTP data of the user stays. */
	TOTP_ON("totp-on", HttpStatus.CONFLICT, "TOTP is on for this OpenCelium user."),

	/**
	 * A confirmation of the TOTP setup for an OpenCelium user without an unconfirmed setup: a user that started none,
	 * and a user that has TOTP on.
	 */
	NO_TOTP_SETUP("no-totp-setup", HttpStatus.CONFLICT, "The OpenCelium user has no TOTP setup to confirm."),

	/**
	 * A confirmation of the TOTP setup with a TOTP code that is not the code of the TOTP secret of the setup, or that is
	 * not 6 digits. The status code is 400 and not 401, because 401 means a session JWT that is not valid.
	 */
	INVALID_TOTP_CODE("invalid-totp-code", HttpStatus.BAD_REQUEST, "The TOTP code is not correct."),

	/**
	 * A confirmation body that is not JSON, a JSON body above {@value #MAX_BODY_BYTES} bytes, or a body that lacks the
	 * TOTP code or whose TOTP code is too long.
	 */
	BAD_TOTP_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a TOTP code of at most " + AuthError.MAX_LENGTH + " characters."),

	/**
	 * The end of a login with a code that is not a TOTP code of the TOTP secret of the user at this time, that is not a
	 * recovery code that the user has not used, or that core accepted already for the user: a TOTP code of a time step
	 * that is not later than the last accepted one, or a recovery code that a login used. The TOTP challenge stays
	 * valid. The status code is 401 because the request has no session JWT: a 401 here cannot mean a session JWT that
	 * is not valid.
	 */
	INVALID_TOTP_LOGIN_CODE("invalid-totp-code", HttpStatus.UNAUTHORIZED, "The TOTP code is not correct."),

	/**
	 * A code of a user whose TOTP block is on, at the end of a login or at the end of TOTP: too many wrong codes came.
	 * Core compares no code and uses no recovery code, also for a code that is correct. The wrong code that reaches the
	 * limit gets it too.
	 */
	TOTP_BLOCKED("totp-blocked", HttpStatus.TOO_MANY_REQUESTS,
			"Too many wrong codes. The OpenCelium user cannot use a code for a while."),

	/**
	 * The end of a login with a TOTP challenge that core does not know, that reached its end, that a correct TOTP code
	 * used already, or whose user does not exist or has TOTP off any more. The HTTP client logs in again with the
	 * password.
	 */
	TOTP_CHALLENGE_ENDED("totp-challenge-ended", HttpStatus.UNAUTHORIZED, "The TOTP challenge ended. Log in again."),

	/**
	 * An end-of-login body that is not JSON, that lacks the TOTP challenge or the TOTP code, or that has a value that is
	 * too long. A body above {@value #MAX_BODY_BYTES} bytes never reaches the end of the login: the security chain
	 * refuses it first with {@link #BODY_TOO_LARGE}.
	 */
	BAD_TOTP_LOGIN_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a TOTP challenge and a TOTP code of at most " + AuthError.MAX_LENGTH
					+ " characters each."),

	/**
	 * An end of TOTP for an OpenCelium user without TOTP on: a user that has no TOTP data, and a user whose TOTP setup is
	 * not confirmed. The TOTP data of the user stays.
	 */
	TOTP_OFF("totp-off", HttpStatus.CONFLICT, "TOTP is off for this OpenCelium user."),

	/**
	 * An end of TOTP with a password that is not the password of the user, with a code that is not a TOTP code of the TOTP
	 * secret of the user at this time, that is not an unused recovery code of the user, or that core accepted already for
	 * the user. TOTP stays on. The status code is 400 and not 401, because 401 means a session JWT that is not valid.
	 */
	INVALID_DISABLE_CREDENTIALS("invalid-credentials", HttpStatus.BAD_REQUEST,
			"The password or the code is not correct."),

	/**
	 * An end-of-TOTP body that is not JSON, a JSON body above {@value #MAX_BODY_BYTES} bytes, or a body that lacks the
	 * password or the code or that has a value that is too long.
	 */
	BAD_DISABLE_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a password and a code of at most " + AuthError.MAX_LENGTH
					+ " characters each."),

	/**
	 * A change of the own password or of the own email with a current password that is not the password of the user. The
	 * data of the user stays. The status code is 400 and not 401, because 401 means a session JWT that is not valid.
	 */
	INVALID_CURRENT_PASSWORD("invalid-credentials", HttpStatus.BAD_REQUEST, "The current password is not correct."),

	/**
	 * A change of the own password with a new password that breaks a password rule: fewer than
	 * {@value PasswordRules#MIN_CHARACTERS} characters, or more than {@value PasswordRules#MAX_UTF8_BYTES} bytes in
	 * UTF-8. The text names no password.
	 */
	INVALID_PASSWORD("invalid-password", HttpStatus.BAD_REQUEST,
			"The new password must have " + PasswordRules.MIN_CHARACTERS + " characters or more, and at most "
					+ PasswordRules.MAX_UTF8_BYTES + " bytes in UTF-8."),

	/**
	 * A change of the own email with a text that has not the form of an email. The text names no email.
	 */
	INVALID_EMAIL("invalid-email", HttpStatus.BAD_REQUEST,
			"The email must have 1 '@' with a character before it and after it, and no whitespace and no control"
					+ " character."),

	/**
	 * A change of the own password or of the own email for an OpenCelium user whose password and email core does not
	 * keep alone: a user with an LDAP link or an OIDC link, a user without a password in core, and each user in the
	 * cloud mode, where the Service Portal holds them.
	 */
	NOT_LOCAL_USER("not-local-user", HttpStatus.CONFLICT,
			"Core does not keep the password and the email of this OpenCelium user, so it cannot change them."),

	/**
	 * A change of the own email to an email that another OpenCelium user has as its email, in any letter case, or as its
	 * username. The data of the user stays. The text names no email.
	 */
	OWN_EMAIL_TAKEN("email-taken", HttpStatus.CONFLICT,
			"Another OpenCelium user has this email as its email or as its username."),

	/**
	 * A body of the change of the own password that is not JSON, that lacks the current password or the new password,
	 * or that has a password that is too long.
	 */
	BAD_OWN_PASSWORD_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a current password and a new password of at most " + AuthError.MAX_LENGTH
					+ " characters each."),

	/**
	 * A body of the change of the own email that is not JSON, that lacks the current password or the email, or that has
	 * a current password that is too long.
	 */
	BAD_OWN_EMAIL_REQUEST("bad-request", HttpStatus.BAD_REQUEST,
			"The body must be JSON with a current password of at most " + AuthError.MAX_LENGTH
					+ " characters and an email.");

	/**
	 * The longest value that a body of an authentication endpoint takes for a name, a password, a TOTP challenge or a
	 * code: a bound for the query, for the hash and for the body that core reads. The errors of a bad request name it.
	 */
	public static final int MAX_LENGTH = 256;

	/**
	 * The largest body in bytes that an endpoint of the authentication takes. A valid body of such an endpoint has at
	 * most 2 values of {@value #MAX_LENGTH} characters, and with a JSON escape of 6 bytes for each character it stays
	 * below this limit.
	 */
	public static final int MAX_BODY_BYTES = 8 * 1024;

	static final String CODE_FIELD = "code";

	/** The field of the error {@link #ACCESS_DENIED} for a request on a list: the keys of the refused resources. */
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

	/** The response with a new problem detail: a problem detail is mutable, so no response shares one. */
	public ResponseEntity<ProblemDetail> response() {
		return ResponseEntity.status(status).body(problem());
	}

	/** A new problem detail of this error, with the error code. */
	public ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty(CODE_FIELD, code);
		return problem;
	}

}
