package io.opencelium.core.auth.login;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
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
import io.opencelium.core.auth.login.LoginResult.Refusal;
import io.opencelium.core.auth.session.TokenResponse;
import io.opencelium.core.config.ApiPath;

/**
 * The endpoint of the login of an OpenCelium user with a name and a password; the name is a username or an email. The
 * login service compares them ({@link LoginService}). A correct pair starts a session, and the response holds its
 * session JWT and its refresh token. A user with TOTP on starts no session with the password: the response holds only
 * a TOTP challenge, which the HTTP client gives back with a TOTP code at the end of the login. A wrong password gets
 * the same response with TOTP on and off. A refused login gets an error response with a code ({@link AuthError}):
 * <ul>
 * <li>A wrong name and a wrong password get the same response, so that it does not show which names exist.</li>
 * <li>A locked user gets a response of its own only with the correct password.</li>
 * <li>An LDAP login that no LDAP server answers gets a response of its own, with no server URL.</li>
 * <li>An LDAP login that got no place, because others still wait for the LDAP servers, gets a response of its own.</li>
 * <li>A first LDAP login whose LDAP account has the username or the email of another user gets a response of its own
 * for each, only with the correct LDAP password. The response names neither value.</li>
 * <li>A body that is not JSON, without a name or a password, or with a field longer than
 * {@value AuthError#MAX_LENGTH} characters gets the response of a bad request. The security chain refuses a body above
 * {@value AuthError#MAX_BODY_BYTES} bytes before the login.</li>
 * </ul>
 * Each refused login writes 1 line to the log with the code and the reason, never with the name or the password: a
 * person can type a password into the field of the name.
 */
@RestController
@Tag(name = LoginController.TAG, description = "The login of an OpenCelium user with a name and a password, without"
		+ " TOTP or as the first step of a login with TOTP.")
final class LoginController {

	static final String TAG = "Login";

	static final String PATH = ApiPath.PREFIX + "/auth";

	private static final Log log = LogFactory.getLog(LoginController.class);

	private final LoginService logins;

	LoginController(LoginService logins) {
		this.logins = logins;
	}

	/**
	 * @throws IllegalStateException when the login cannot read the user, for example because the database does not
	 *                               answer
	 */
	@PostMapping(PATH)
	@Operation(summary = "Log in with a name and a password",
			description = "The name is the username or the email of an OpenCelium user of the current tenant. A correct"
					+ " pair starts a session, and the body holds the session JWT and the refresh token. An OpenCelium"
					+ " user with TOTP on starts no session here: the body holds only a TOTP challenge, which the HTTP"
					+ " client gives back with a TOTP code to the end of the login with TOTP. A wrong name and a wrong"
					+ " password get the same response, with TOTP on and off.")
	@ApiResponse(responseCode = "200",
			description = "The pair is correct. Without TOTP the body holds the tokens of the new session. With TOTP"
					+ " on, the body holds only the TOTP challenge, and the response has the header Cache-Control:"
					+ " no-store.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(oneOf = { TokenResponse.class, TotpChallengeResponse.class })))
	@ApiResponse(responseCode = "400", description = "bad-request: the body is not JSON, a field is missing, or a"
			+ " field has more than " + AuthError.MAX_LENGTH + " characters.")
	@ApiResponse(responseCode = "401", description = "invalid-credentials: no OpenCelium user has the name, or the"
			+ " password is not correct.")
	@ApiResponse(responseCode = "403", description = "user-locked: the OpenCelium user is locked. Only a correct"
			+ " password gets this error.")
	@ApiResponse(responseCode = "409", description = "username-taken: at a first LDAP login, another OpenCelium user"
			+ " has the username of the LDAP account as its username or its email. email-taken: at a first LDAP"
			+ " login, another OpenCelium user has the email of the LDAP account. Only a correct LDAP password gets"
			+ " these errors.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body has more than "
			+ AuthError.MAX_BODY_BYTES + " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body is a multipart body.")
	@ApiResponse(responseCode = "503", description = "ldap-unavailable: no LDAP server answered. The login can"
			+ " succeed later. ldap-busy: core lets a limited number of LDAP logins wait for the LDAP servers at the"
			+ " same time. This login got no place in 5 seconds, or too many logins wait for a place already. Core sent"
			+ " no request to an LDAP server. A login with a password in core does not get this error. Try again"
			+ " later.")
	ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
		return switch (logins.login(request.username(), request.password())) {
			case LoginResult.SessionStarted started -> ResponseEntity.ok(TokenResponse.of(started.tokens()));
			case LoginResult.TotpRequired totp -> ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.body(new TotpChallengeResponse(totp.totpChallenge()));
			case LoginResult.Refused refused -> refuse(refused.refusal());
		};
	}

	/**
	 * A login that the login strategies refused: the response of a locked user, of no LDAP server that answers, of an
	 * LDAP login without a place, of a username or an email that another user has, or of a wrong name or password.
	 */
	private static ResponseEntity<ProblemDetail> refuse(Refusal refusal) {
		AuthError error = switch (refusal) {
			case USER_LOCKED -> AuthError.USER_LOCKED;
			case LDAP_UNAVAILABLE -> AuthError.LDAP_UNAVAILABLE;
			case LDAP_BUSY -> AuthError.LDAP_BUSY;
			case USERNAME_TAKEN -> AuthError.USERNAME_TAKEN;
			case EMAIL_TAKEN -> AuthError.EMAIL_TAKEN;
			case WRONG_NAME_OR_PASSWORD, NO_LOGIN_STRATEGY, OTHER -> AuthError.INVALID_CREDENTIALS;
		};
		logRefusal(error, reasonOf(refusal));
		return error.response();
	}

	/**
	 * A login body that is not JSON, also a body of another content type such as a form, that lacks the name or the
	 * password, or that has a field longer than {@value AuthError#MAX_LENGTH} characters. The log line names no value
	 * of the body. The default handler of Spring logs these errors with the refused value, and the value can be a
	 * password.
	 */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody() {
		logRefusal(AuthError.BAD_REQUEST, "the body is not valid");
		return AuthError.BAD_REQUEST.response();
	}

	/** A fixed text for each refusal, for the log: it holds no value of the request. */
	private static String reasonOf(Refusal refusal) {
		return switch (refusal) {
			case USER_LOCKED -> "the OpenCelium user is locked";
			case WRONG_NAME_OR_PASSWORD -> "no OpenCelium user has the name, or the password is not correct";
			case NO_LOGIN_STRATEGY -> "the deployment mode has no login strategy for a password";
			case LDAP_UNAVAILABLE -> "no LDAP server answered";
			case LDAP_BUSY -> "other LDAP logins still wait for the LDAP servers";
			case USERNAME_TAKEN -> "another OpenCelium user has the username of the LDAP account as its username or its email";
			case EMAIL_TAKEN -> "another OpenCelium user has the email of the LDAP account";
			case OTHER -> "a login strategy refused it";
		};
	}

	private static void logRefusal(AuthError error, String reason) {
		log.info("A login failed with the code " + error.code() + ": " + reason + ".");
	}

	/**
	 * The response to the correct password of a user with TOTP on.
	 *
	 * @param totpChallenge the TOTP challenge; {@link #toString()} does not show it, because Spring writes the body of a
	 *                      response to the log at the level DEBUG
	 */
	@Schema(description = "The first step of a login with TOTP: the password is correct, and the session starts only"
			+ " after a TOTP code.")
	record TotpChallengeResponse(@Schema(description = "The TOTP challenge, for the end of the login with TOTP. It is"
			+ " valid for a short time.", requiredMode = Schema.RequiredMode.REQUIRED) String totpChallenge) {

		@Override
		public String toString() {
			return "TotpChallengeResponse[totpChallenge=****]";
		}

	}

	/**
	 * @param username a username or an email of a user of the current tenant
	 * @param password the password; {@link #toString()} shows neither value, because a person can type a password into
	 *                 the field of the name
	 */
	@Schema(description = "The name and the password of the login.")
	record LoginRequest(
			@Schema(description = "The username or the email of the OpenCelium user.")
			@NotNull @Size(max = AuthError.MAX_LENGTH) String username,
			@Schema(description = "The password of the OpenCelium user in core or in LDAP.")
			@NotNull @Size(max = AuthError.MAX_LENGTH) String password) {

		@Override
		public String toString() {
			return "LoginRequest[username=****, password=****]";
		}

	}

}
