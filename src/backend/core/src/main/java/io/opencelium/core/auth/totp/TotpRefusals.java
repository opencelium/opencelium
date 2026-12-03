package io.opencelium.core.auth.totp;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.totp.TotpConfirmResult.ConfirmRefusal;
import io.opencelium.core.auth.totp.TotpDisableResult.DisableRefusal;
import io.opencelium.core.auth.totp.TotpLoginResult.LoginRefusal;
import io.opencelium.core.auth.totp.TotpSetupResult.SetupRefusal;

/**
 * The error responses of the TOTP endpoints: for a refusal of {@link TotpService}, and for a body that is not valid
 * ({@link TotpBodyAdvice}). Each gets an error response with a code ({@link AuthError}) and 1 log line with the path
 * and the reason. No log line holds a TOTP secret, a TOTP challenge, a code, a recovery code, a password or a token.
 */
final class TotpRefusals {

	/** The log lines keep the name of the controller, so a filter on that name still finds them. */
	private static final Log log = LogFactory.getLog(TotpController.class);

	private TotpRefusals() {
	}

	static ResponseEntity<ProblemDetail> response(String path, SetupRefusal refusal, String reason) {
		return refuse(path, switch (refusal) {
			case TOTP_NOT_AVAILABLE -> AuthError.TOTP_NOT_AVAILABLE;
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case TOTP_ON -> AuthError.TOTP_ON;
		}, reason);
	}

	static ResponseEntity<ProblemDetail> response(String path, ConfirmRefusal refusal, String reason) {
		return refuse(path, switch (refusal) {
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case NO_SETUP -> AuthError.NO_TOTP_SETUP;
			case WRONG_CODE -> AuthError.INVALID_TOTP_CODE;
		}, reason);
	}

	static ResponseEntity<ProblemDetail> response(String path, LoginRefusal refusal, String reason) {
		return refuse(path, switch (refusal) {
			case TOTP_NOT_AVAILABLE -> AuthError.TOTP_NOT_AVAILABLE;
			case CHALLENGE_ENDED -> AuthError.TOTP_CHALLENGE_ENDED;
			case BLOCKED -> AuthError.TOTP_BLOCKED;
			case WRONG_CODE -> AuthError.INVALID_TOTP_LOGIN_CODE;
			case USER_LOCKED -> AuthError.USER_LOCKED;
		}, reason);
	}

	/** A wrong password and a wrong code get the same error, so the response does not show which one is wrong. */
	static ResponseEntity<ProblemDetail> response(String path, DisableRefusal refusal, String reason) {
		return refuse(path, switch (refusal) {
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case TOTP_OFF -> AuthError.TOTP_OFF;
			case WRONG_PASSWORD, WRONG_CODE -> AuthError.INVALID_DISABLE_CREDENTIALS;
			case BLOCKED -> AuthError.TOTP_BLOCKED;
		}, reason);
	}

	/**
	 * @param path   the path of the endpoint, a constant of {@link TotpController} and never a value of the request
	 * @param error  the error of the response
	 * @param reason the reason for the log line, which holds no value of the request
	 */
	static ResponseEntity<ProblemDetail> refuse(String path, AuthError error, String reason) {
		log.info("A request to " + path + " was refused with the code " + error.code() + ": " + reason + ".");
		return error.response();
	}

}
