package io.opencelium.core.auth.totp;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.UserPrincipal;

/**
 * The endpoint of the end of TOTP of the current OpenCelium user: the user of the session JWT of the request gives its
 * password and a code, a TOTP code of the authenticator app or a recovery code. The TOTP service examines them and
 * deletes the TOTP data of the user ({@link TotpService#turnOff}), and its comment gives the steps and their order. The
 * response has the status code 204 and no body. A refused request gets an error response with a code
 * ({@link AuthError}) and keeps TOTP on:
 * <ul>
 * <li>A user that does not exist any more gets {@code session-ended}. A user without TOTP on, also a user with an
 * unconfirmed setup, gets {@code totp-off}.</li>
 * <li>A wrong password and a wrong code get the same response, {@code invalid-credentials} with the status code 400,
 * so that it does not show which of the 2 is wrong: a 401 means a session JWT that is not valid.</li>
 * <li>A code during the TOTP block of the user, also a correct one, and the wrong code that starts the block get
 * {@code totp-blocked}.</li>
 * <li>A body that is not JSON, that lacks a value, or that has a value longer than {@value AuthError#MAX_LENGTH}
 * characters gets {@code bad-request}.</li>
 * </ul>
 * The log gets 1 line for each refused request, with the ID of the user and never a password, a code, a recovery code
 * or a TOTP secret: no body of this endpoint is written to the log, because the {@code toString} of the request holds
 * no value.
 */
@RestController
final class TotpDisableController {

	static final String PATH = "/api/auth/totp/disable";

	private static final Log log = LogFactory.getLog(TotpDisableController.class);

	private final TotpService totp;

	TotpDisableController(TotpService totp) {
		this.totp = totp;
	}

	/**
	 * @throws IllegalStateException when the requests that run at the same time change the TOTP block of the user on
	 *                               each try for an attempt
	 */
	@PostMapping(PATH)
	ResponseEntity<?> disable(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpDisableRequest request) {
		return switch (totp.turnOff(principal, request.password(), request.code())) {
			case TotpDisableResult.TurnedOff _ -> ResponseEntity.noContent().build();
			case TotpDisableResult.Refused refused -> refuse(refused);
		};
	}

	/** The error response of each refusal, and the log line with the reason of the TOTP service. */
	private static ResponseEntity<ProblemDetail> refuse(TotpDisableResult.Refused refused) {
		AuthError error = switch (refused.refusal()) {
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case TOTP_OFF -> AuthError.TOTP_OFF;
			case WRONG_PASSWORD, WRONG_CODE -> AuthError.INVALID_DISABLE_CREDENTIALS;
			case BLOCKED -> AuthError.TOTP_BLOCKED;
		};
		logRefusal(error, refused.reason());
		return error.response();
	}

	/**
	 * A body that is not JSON, also a body of another content type such as a form, that lacks a value, or that has a
	 * value longer than {@value AuthError#MAX_LENGTH} characters. The log line names no value of the body: the
	 * default handler of Spring logs these errors with the refused value, and the value is a password or a code.
	 */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody() {
		logRefusal(AuthError.BAD_DISABLE_REQUEST, "the body is not valid");
		return AuthError.BAD_DISABLE_REQUEST.response();
	}

	private static void logRefusal(AuthError error, String reason) {
		log.info("The end of TOTP was refused with the code " + error.code() + ": " + reason + ".");
	}

	/**
	 * @param password the password of the current user, at most {@value AuthError#MAX_LENGTH} characters, a bound
	 *                 for the hash that core computes
	 * @param code     a TOTP code of the authenticator app or a recovery code, at most {@value AuthError#MAX_LENGTH}
	 *                 characters; {@link #toString()} shows neither value
	 */
	record TotpDisableRequest(@NotNull @Size(max = AuthError.MAX_LENGTH) String password,
			@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpDisableRequest[password=****, code=****]";
		}

	}

}
