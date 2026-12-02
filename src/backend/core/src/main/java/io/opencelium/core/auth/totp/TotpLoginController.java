package io.opencelium.core.auth.totp;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.session.TokenResponse;

/**
 * The endpoint of the end of a login with TOTP on: the HTTP client gives the TOTP challenge that the login with the
 * password gave, and a code, a TOTP code of the authenticator app or a recovery code. The TOTP service examines them
 * ({@link TotpService#login}), and its comment gives the steps and their order. A correct code that core did not accept
 * before starts a session, and the response holds its session JWT and its refresh token. The endpoint is open and
 * ignores a bearer token, as the login does. A refused request gets an error response with a code ({@link AuthError})
 * and starts no session:
 * <ul>
 * <li>Each request in the cloud mode gets {@code totp-not-available}.</li>
 * <li>A TOTP challenge that core does not know, that reached its end, that another request used, or whose user does
 * not exist or has TOTP off any more gets {@code totp-challenge-ended}. The HTTP client logs in again with the
 * password.</li>
 * <li>A code during the TOTP block of the user, also a correct one, and the wrong code that starts the block get
 * {@code totp-blocked}.</li>
 * <li>A wrong code gets {@code invalid-totp-code} with the status code 401, and the TOTP challenge stays valid, so the
 * person tries again.</li>
 * <li>A locked user gets {@code user-locked}, only after a correct code.</li>
 * <li>A body that is not JSON, that lacks a value, or that has a value longer than {@value AuthError#MAX_LENGTH}
 * characters gets {@code bad-request}.</li>
 * </ul>
 * The log gets 1 line for each refused request, with the ID of the user when core knows it, and never a TOTP challenge,
 * a code, a recovery code or a token: no body of this endpoint is written to the log, because the {@code toString} of
 * the request holds no value.
 */
@RestController
final class TotpLoginController {

	static final String PATH = "/api/auth/totp/login";

	private static final Log log = LogFactory.getLog(TotpLoginController.class);

	private final TotpService totp;

	TotpLoginController(TotpService totp) {
		this.totp = totp;
	}

	/**
	 * @throws IllegalStateException when the requests that run at the same time change the TOTP block of the user on
	 *                               each try for an attempt
	 */
	@PostMapping(PATH)
	ResponseEntity<?> login(@Valid @RequestBody TotpLoginRequest request) {
		return switch (totp.login(request.totpChallenge(), request.code())) {
			case TotpLoginResult.SessionStarted started -> ResponseEntity.ok(TokenResponse.of(started.tokens()));
			case TotpLoginResult.Refused refused -> refuse(refused);
		};
	}

	/** The error response of each refusal, and the log line with the reason of the TOTP service. */
	private static ResponseEntity<ProblemDetail> refuse(TotpLoginResult.Refused refused) {
		AuthError error = switch (refused.refusal()) {
			case TOTP_NOT_AVAILABLE -> AuthError.TOTP_NOT_AVAILABLE;
			case CHALLENGE_ENDED -> AuthError.TOTP_CHALLENGE_ENDED;
			case BLOCKED -> AuthError.TOTP_BLOCKED;
			case WRONG_CODE -> AuthError.INVALID_TOTP_LOGIN_CODE;
			case USER_LOCKED -> AuthError.USER_LOCKED;
		};
		logRefusal(error, refused.reason());
		return error.response();
	}

	/**
	 * A body that is not JSON, also a body of another content type such as a form, that lacks a value, or that has a
	 * value longer than {@value AuthError#MAX_LENGTH} characters. The log line names no value of the body: the
	 * default handler of Spring logs these errors with the refused value, and the value is a TOTP challenge or a TOTP
	 * code.
	 */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody() {
		logRefusal(AuthError.BAD_TOTP_LOGIN_REQUEST, "the body is not valid");
		return AuthError.BAD_TOTP_LOGIN_REQUEST.response();
	}

	private static void logRefusal(AuthError error, String reason) {
		log.info("The end of a login with TOTP was refused with the code " + error.code() + ": " + reason + ".");
	}

	/**
	 * @param totpChallenge the TOTP challenge that the response of the login gave, at most
	 *                      {@value AuthError#MAX_LENGTH} characters, a bound for the body that core reads
	 * @param code          the TOTP code of the authenticator app or a recovery code, at most
	 *                      {@value AuthError#MAX_LENGTH} characters; {@link #toString()} shows neither value
	 */
	record TotpLoginRequest(@NotNull @Size(max = AuthError.MAX_LENGTH) String totpChallenge,
			@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpLoginRequest[totpChallenge=****, code=****]";
		}

	}

}
