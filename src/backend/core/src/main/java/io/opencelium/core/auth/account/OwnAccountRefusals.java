package io.opencelium.core.auth.account;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.account.OwnAccountResult.Refusal;

/**
 * The error responses of the endpoints of the own account: for a refusal of {@link OwnAccountService}, and for a body
 * that is not valid ({@link OwnAccountBodyAdvice}). Each gets an error response with a code ({@link AuthError}) and 1
 * log line with the path and the reason. No log line holds a password or an email.
 */
final class OwnAccountRefusals {

	/** The log lines keep the name of the controller, so a filter on that name still finds them. */
	private static final Log log = LogFactory.getLog(OwnAccountController.class);

	private OwnAccountRefusals() {
	}

	/**
	 * A wrong current password gets the status code 400 and not 401, because 401 means a session JWT that is not valid.
	 */
	static ResponseEntity<ProblemDetail> response(String path, Refusal refusal, String reason) {
		return refuse(path, switch (refusal) {
			case NOT_LOCAL_USER -> AuthError.NOT_LOCAL_USER;
			case INVALID_PASSWORD -> AuthError.INVALID_PASSWORD;
			case INVALID_EMAIL -> AuthError.INVALID_EMAIL;
			case WRONG_PASSWORD -> AuthError.INVALID_CURRENT_PASSWORD;
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case USER_LOCKED -> AuthError.USER_LOCKED;
			case EMAIL_TAKEN -> AuthError.OWN_EMAIL_TAKEN;
		}, reason);
	}

	/**
	 * @param path   the path of the endpoint, a constant of {@link OwnAccountController} and never a value of the request
	 * @param error  the error of the response
	 * @param reason the reason for the log line, which holds no value of the request
	 */
	static ResponseEntity<ProblemDetail> refuse(String path, AuthError error, String reason) {
		log.info("A request to " + path + " was refused with the code " + error.code() + ": " + reason + ".");
		return error.response();
	}

}
