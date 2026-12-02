package io.opencelium.core.auth.totp;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.CacheControl;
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
 * The endpoint of the confirmation of the TOTP setup of the current OpenCelium user with a TOTP code: the user of the
 * session JWT of the request. The TOTP service compares the code and turns on TOTP
 * ({@link TotpService#confirmSetup}). The response of a correct TOTP code holds 10 new recovery codes. It is the only
 * response that shows them, so the response is not cached, and no body of this endpoint is written to the log: the
 * {@code toString} of the request and of the response holds no value. A refused confirmation gets an error response
 * with a code ({@link AuthError}) and changes nothing; the setup stays and a new try is possible:
 * <ul>
 * <li>A user without an unconfirmed setup, also a user with TOTP on, gets {@code no-totp-setup}.</li>
 * <li>A TOTP code that is wrong for the TOTP secret of the setup gets {@code invalid-totp-code}, with the status code
 * 400: a 401 means a session JWT that is not valid.</li>
 * <li>A body that is not JSON, without a TOTP code, or with a TOTP code longer than
 * {@value AuthError#MAX_LENGTH} characters gets {@code bad-request}. A TOTP code of another form than 6 digits,
 * up to that length, gets {@code invalid-totp-code}.</li>
 * <li>A user that does not exist any more gets {@code session-ended}, as for the current user.</li>
 * </ul>
 * The log gets 1 line for each refused request, with the ID of the user and never a TOTP code, a recovery code or a
 * TOTP secret.
 */
@RestController
final class TotpConfirmController {

	static final String PATH = "/api/auth/totp/confirm";

	private static final Log log = LogFactory.getLog(TotpConfirmController.class);

	private final TotpService totp;

	TotpConfirmController(TotpService totp) {
		this.totp = totp;
	}

	/** @throws IllegalStateException when each try finds other TOTP data of the user than the one before it */
	@PostMapping(PATH)
	ResponseEntity<?> confirm(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpConfirmRequest request) {
		return switch (totp.confirmSetup(principal, request.code())) {
			case TotpConfirmResult.TurnedOn turnedOn -> ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.body(new TotpConfirmResponse(turnedOn.recoveryCodes()));
			case TotpConfirmResult.Refused refused -> refuse(refused);
		};
	}

	/** The error response of each refusal, and the log line with the reason of the TOTP service. */
	private static ResponseEntity<ProblemDetail> refuse(TotpConfirmResult.Refused refused) {
		AuthError error = switch (refused.refusal()) {
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case NO_SETUP -> AuthError.NO_TOTP_SETUP;
			case WRONG_CODE -> AuthError.INVALID_TOTP_CODE;
		};
		logRefusal(error, refused.reason());
		return error.response();
	}

	/**
	 * A body that is not JSON, also a body of another content type, without a TOTP code, or with a TOTP code longer
	 * than {@value AuthError#MAX_LENGTH} characters. The log line names no value of the body: the default handler
	 * of Spring logs these errors with the refused value, and the value is a TOTP code.
	 */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody() {
		logRefusal(AuthError.BAD_TOTP_REQUEST, "the body is not valid");
		return AuthError.BAD_TOTP_REQUEST.response();
	}

	private static void logRefusal(AuthError error, String reason) {
		log.info("A TOTP confirmation was refused with the code " + error.code() + ": " + reason + ".");
	}

	/**
	 * @param code the TOTP code of the authenticator app, at most {@value AuthError#MAX_LENGTH} characters, a
	 *             bound for the body that core reads; {@link #toString()} does not show it
	 */
	record TotpConfirmRequest(@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpConfirmRequest[code=****]";
		}

	}

	/**
	 * @param recoveryCodes the new recovery codes, each a text of 10 digits; {@link #toString()} does not show them:
	 *                      Spring writes the body of a response to the log at the level DEBUG
	 */
	record TotpConfirmResponse(List<String> recoveryCodes) {

		TotpConfirmResponse {
			recoveryCodes = List.copyOf(recoveryCodes);
		}

		@Override
		public String toString() {
			return "TotpConfirmResponse[recoveryCodes=****]";
		}

	}

}
