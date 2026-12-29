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

	/** The default handler of Spring logs the refused value, which can be a password. */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody() {
		logRefusal(AuthError.BAD_REQUEST, "the body is not valid");
		return AuthError.BAD_REQUEST.response();
	}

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

	/** Without the name: a person can type a password into the field of the name. */
	private static void logRefusal(AuthError error, String reason) {
		log.info("A login failed with the code " + error.code() + ": " + reason + ".");
	}

	/**
	 * {@link #toString()} masks the TOTP challenge, because Spring writes the body of a response to the log at the
	 * level DEBUG.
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
	 * {@link #toString()} masks also the name: a person can type a password into the field of the name, and Spring
	 * writes the body of a request to the log at the level DEBUG.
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
