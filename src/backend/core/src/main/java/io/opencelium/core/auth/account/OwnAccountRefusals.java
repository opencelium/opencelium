package io.opencelium.core.auth.account;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.account.OwnAccountResult.Refusal;

final class OwnAccountRefusals {

	/** The name of the controller, so that a log filter on that name still finds these lines. */
	private static final Log log = LogFactory.getLog(OwnAccountController.class);

	private OwnAccountRefusals() {
	}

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

	/** The log shows {@code path} and {@code reason}, so neither may hold a value of the request. */
	static ResponseEntity<ProblemDetail> refuse(String path, AuthError error, String reason) {
		log.info("A request to " + path + " was refused with the code " + error.code() + ": " + reason + ".");
		return error.response();
	}

}
