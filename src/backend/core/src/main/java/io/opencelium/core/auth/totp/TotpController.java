package io.opencelium.core.auth.totp;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.servlet.HandlerMapping;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.auth.session.TokenResponse;
import io.opencelium.core.auth.totp.TotpConfirmResult.ConfirmRefusal;
import io.opencelium.core.auth.totp.TotpDisableResult.DisableRefusal;
import io.opencelium.core.auth.totp.TotpLoginResult.LoginRefusal;
import io.opencelium.core.auth.totp.TotpSetupResult.SetupRefusal;
import io.opencelium.core.secrets.NewTotpSecret;

/**
 * The HTTP endpoints of TOTP. Each endpoint makes 1 call of {@link TotpService}, which holds the rules, and changes the
 * result into a response. A refusal gets an error response with a code ({@link AuthError}) and 1 log line with the
 * reason of the service. No log line and no {@code toString} of a body holds a TOTP secret, a TOTP challenge, a code, a
 * recovery code, a password or a token.
 * <p>
 * The end of a login is open (see {@link TotpConfig}): the session starts only after the code. The other endpoints act
 * for the user of the session JWT of the request.
 */
@RestController
final class TotpController {

	static final String SETUP_PATH = "/api/auth/totp/setup";

	static final String CONFIRM_PATH = "/api/auth/totp/confirm";

	static final String LOGIN_PATH = "/api/auth/totp/login";

	static final String DISABLE_PATH = "/api/auth/totp/disable";

	private static final String BAD_BODY = "the body is not valid";

	private static final Log log = LogFactory.getLog(TotpController.class);

	private final TotpService totp;

	TotpController(TotpService totp) {
		this.totp = totp;
	}

	/** Spring Security gives the response {@code Cache-Control: no-store}, so no cache keeps the TOTP secret. */
	@PostMapping(SETUP_PATH)
	ResponseEntity<?> setup(@AuthenticationPrincipal UserPrincipal principal) {
		return switch (totp.startSetup(principal)) {
			case TotpSetupResult.Started started -> ResponseEntity.ok(TotpSetupResponse.of(started.secret()));
			case TotpSetupResult.Refused refused -> refuse(SETUP_PATH, error(refused.refusal()), refused.reason());
		};
	}

	/** The only response that shows the recovery codes, so it says that no cache keeps it. */
	@PostMapping(CONFIRM_PATH)
	ResponseEntity<?> confirm(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpConfirmRequest request) {
		return switch (totp.confirmSetup(principal, request.code())) {
			case TotpConfirmResult.TurnedOn turnedOn -> ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.body(new TotpConfirmResponse(turnedOn.recoveryCodes()));
			case TotpConfirmResult.Refused refused -> refuse(CONFIRM_PATH, error(refused.refusal()), refused.reason());
		};
	}

	@PostMapping(LOGIN_PATH)
	ResponseEntity<?> login(@Valid @RequestBody TotpLoginRequest request) {
		return switch (totp.login(request.totpChallenge(), request.code())) {
			case TotpLoginResult.SessionStarted started -> ResponseEntity.ok(TokenResponse.of(started.tokens()));
			case TotpLoginResult.Refused refused -> refuse(LOGIN_PATH, error(refused.refusal()), refused.reason());
		};
	}

	@PostMapping(DISABLE_PATH)
	ResponseEntity<?> disable(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpDisableRequest request) {
		return switch (totp.turnOff(principal, request.password(), request.code())) {
			case TotpDisableResult.TurnedOff _ -> ResponseEntity.noContent().build();
			case TotpDisableResult.Refused refused -> refuse(DISABLE_PATH, error(refused.refusal()), refused.reason());
		};
	}

	/**
	 * A body that is not JSON, also a form, that lacks a value, or that has a value longer than
	 * {@value AuthError#MAX_LENGTH} characters. The default handler of Spring would log the refused value, a code or a
	 * password, so this one logs none. The path is the pattern that Spring matched, so it is 1 of the paths above. The
	 * setup has no body, so each other path is the confirmation.
	 */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody(HttpServletRequest request) {
		String path = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
		return switch (path) {
			case LOGIN_PATH -> refuse(LOGIN_PATH, AuthError.BAD_TOTP_LOGIN_REQUEST, BAD_BODY);
			case DISABLE_PATH -> refuse(DISABLE_PATH, AuthError.BAD_DISABLE_REQUEST, BAD_BODY);
			default -> refuse(CONFIRM_PATH, AuthError.BAD_TOTP_REQUEST, BAD_BODY);
		};
	}

	private static ResponseEntity<ProblemDetail> refuse(String path, AuthError error, String reason) {
		log.info("A request to " + path + " was refused with the code " + error.code() + ": " + reason + ".");
		return error.response();
	}

	private static AuthError error(SetupRefusal refusal) {
		return switch (refusal) {
			case TOTP_NOT_AVAILABLE -> AuthError.TOTP_NOT_AVAILABLE;
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case TOTP_ON -> AuthError.TOTP_ON;
		};
	}

	private static AuthError error(ConfirmRefusal refusal) {
		return switch (refusal) {
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case NO_SETUP -> AuthError.NO_TOTP_SETUP;
			case WRONG_CODE -> AuthError.INVALID_TOTP_CODE;
		};
	}

	private static AuthError error(LoginRefusal refusal) {
		return switch (refusal) {
			case TOTP_NOT_AVAILABLE -> AuthError.TOTP_NOT_AVAILABLE;
			case CHALLENGE_ENDED -> AuthError.TOTP_CHALLENGE_ENDED;
			case BLOCKED -> AuthError.TOTP_BLOCKED;
			case WRONG_CODE -> AuthError.INVALID_TOTP_LOGIN_CODE;
			case USER_LOCKED -> AuthError.USER_LOCKED;
		};
	}

	/** A wrong password and a wrong code get the same error, so the response does not show which one is wrong. */
	private static AuthError error(DisableRefusal refusal) {
		return switch (refusal) {
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case TOTP_OFF -> AuthError.TOTP_OFF;
			case WRONG_PASSWORD, WRONG_CODE -> AuthError.INVALID_DISABLE_CREDENTIALS;
			case BLOCKED -> AuthError.TOTP_BLOCKED;
		};
	}

	/**
	 * @param totpSecret the Base32 text of the TOTP secret
	 * @param otpauthUri the otpauth URI of the TOTP secret
	 */
	record TotpSetupResponse(String totpSecret, String otpauthUri) {

		static TotpSetupResponse of(NewTotpSecret secret) {
			return new TotpSetupResponse(secret.text(), secret.otpauthUri().toString());
		}

		/** Without the TOTP secret: Spring writes the body of a response to the log at the level DEBUG. */
		@Override
		public String toString() {
			return "TotpSetupResponse[totpSecret=****, otpauthUri=****]";
		}

	}

	/** @param code the TOTP code of the authenticator app */
	record TotpConfirmRequest(@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpConfirmRequest[code=****]";
		}

	}

	/** @param recoveryCodes the new recovery codes, each a text of 10 digits */
	record TotpConfirmResponse(List<String> recoveryCodes) {

		TotpConfirmResponse {
			recoveryCodes = List.copyOf(recoveryCodes);
		}

		/** Without the recovery codes: Spring writes the body of a response to the log at the level DEBUG. */
		@Override
		public String toString() {
			return "TotpConfirmResponse[recoveryCodes=****]";
		}

	}

	/**
	 * @param totpChallenge the TOTP challenge that the response of the login gave
	 * @param code          the TOTP code of the authenticator app or a recovery code
	 */
	record TotpLoginRequest(@NotNull @Size(max = AuthError.MAX_LENGTH) String totpChallenge,
			@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpLoginRequest[totpChallenge=****, code=****]";
		}

	}

	/**
	 * @param password the password of the current user
	 * @param code     a TOTP code of the authenticator app or a recovery code
	 */
	record TotpDisableRequest(@NotNull @Size(max = AuthError.MAX_LENGTH) String password,
			@NotNull @Size(max = AuthError.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpDisableRequest[password=****, code=****]";
		}

	}

}
