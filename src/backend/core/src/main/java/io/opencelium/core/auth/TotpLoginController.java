package io.opencelium.core.auth;

import java.time.Clock;
import java.util.OptionalLong;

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

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.secrets.TotpCodes;
import io.opencelium.core.user.UserDocument;
import io.opencelium.core.user.UserService;

/**
 * The end of a login with TOTP on: the HTTP client gives the TOTP challenge of the login ({@link LoginController}) and a
 * TOTP code of the authenticator app. A correct TOTP code that core did not accept before starts a session, and the
 * response holds its session JWT and its refresh token. The endpoint is open and ignores a bearer token, as the login
 * does. The steps run in this order, and each refusal gets an error response with a code ({@link AuthError}) and
 * starts no session:
 * <ol>
 * <li>The cloud mode refuses each request with {@code totp-not-available}, before it reads a tenant document.</li>
 * <li>A TOTP challenge that core does not know, that reached its end, or whose user does not exist or has TOTP off
 * any more gets {@code totp-challenge-ended}. The HTTP client logs in again with the password; no other error code fits
 * these cases. A user that turned TOTP off after the password must not get a session with a TOTP challenge and no
 * TOTP code.</li>
 * <li>A TOTP code that is not correct for the TOTP secret of the user, and a TOTP code that core accepted before for
 * the user, get {@code invalid-totp-code} with the status code 401. The TOTP challenge stays valid, so the person tries
 * again. A TOTP code of a time step that is not later than the last accepted one is a TOTP code that core accepted
 * before. The update that stores the time step also needs the TOTP secret that the code was compared with, so a TOTP
 * code of an old TOTP secret cannot pass after the user got a new one.</li>
 * <li>A locked user gets {@code user-locked}, only after a correct TOTP code, so that a wrong TOTP code does not
 * learn that the user is locked.</li>
 * <li>The TOTP challenge is used in 1 operation of the database. Of 2 requests with 2 correct TOTP codes for 1 TOTP
 * challenge, only 1 uses it and starts a session; the other gets {@code totp-challenge-ended}.</li>
 * </ol>
 * A body that is not JSON, that lacks a value, or that has a value longer than {@value LoginController#MAX_LENGTH}
 * characters gets {@code bad-request}. The log gets 1 line for each refused request, with the ID of the user when core
 * knows it, and never a TOTP challenge, a TOTP code or a token: no body of this endpoint is written to the log, because
 * the {@code toString} of the request holds no value.
 */
@RestController
final class TotpLoginController {

	static final String PATH = "/api/auth/totp/login";

	private static final Log log = LogFactory.getLog(TotpLoginController.class);

	private final DeploymentMode mode;

	private final TotpChallenges challenges;

	private final UserService users;

	private final TotpCodes totpCodes;

	private final SessionService sessions;

	private final Clock clock;

	TotpLoginController(OpenCeliumProperties properties, TotpChallenges challenges, UserService users,
			TotpCodes totpCodes, SessionService sessions, Clock clock) {
		this.mode = properties.deploymentMode();
		this.challenges = challenges;
		this.users = users;
		this.totpCodes = totpCodes;
		this.sessions = sessions;
		this.clock = clock;
	}

	/**
	 * @throws TotpRefusedException when the mode is cloud, the TOTP challenge ended, the TOTP code is not correct or
	 *                              not new, or the user is locked; {@link #refuse} gives the response
	 */
	@PostMapping(PATH)
	ResponseEntity<TokenResponse> login(@Valid @RequestBody TotpLoginRequest request) {
		if (mode == DeploymentMode.CLOUD) {
			throw new TotpRefusedException(AuthError.TOTP_NOT_AVAILABLE, "the deployment mode is cloud");
		}
		TotpChallengeRecord challenge = challenges.find(request.totpChallenge())
			.orElseThrow(() -> new TotpRefusedException(AuthError.TOTP_CHALLENGE_ENDED,
					"the TOTP challenge is unknown or reached its end"));
		UserDocument user = users.findById(challenge.userId())
			.filter(UserDocument::isTotpOn)
			.orElseThrow(() -> new TotpRefusedException(AuthError.TOTP_CHALLENGE_ENDED,
					"the OpenCelium user " + challenge.userId()
							+ " of the TOTP challenge does not exist or has TOTP off"));
		OptionalLong timeStep = totpCodes.acceptedTimeStep(user.totp().secret(), request.code(), clock.instant());
		if (timeStep.isEmpty()) {
			throw new TotpRefusedException(AuthError.INVALID_TOTP_LOGIN_CODE,
					"the TOTP code of the OpenCelium user " + user.id() + " is not correct");
		}
		if (!users.useTotpTimeStep(user.id(), user.totp().secret(), timeStep.getAsLong())) {
			throw new TotpRefusedException(AuthError.INVALID_TOTP_LOGIN_CODE,
					"the TOTP code of the OpenCelium user " + user.id()
							+ " was accepted before, or the TOTP secret changed");
		}
		if (user.locked()) {
			throw new TotpRefusedException(AuthError.USER_LOCKED,
					"the OpenCelium user " + user.id() + " is locked");
		}
		if (!challenges.use(challenge)) {
			throw new TotpRefusedException(AuthError.TOTP_CHALLENGE_ENDED,
					"another request used the TOTP challenge of the OpenCelium user " + user.id() + " first");
		}
		return ResponseEntity.ok(TokenResponse.of(sessions.start(LoginUser.of(user))));
	}

	@ExceptionHandler(TotpRefusedException.class)
	ResponseEntity<ProblemDetail> refuse(TotpRefusedException refusal) {
		logRefusal(refusal.error(), refusal.getMessage());
		return refusal.error().response();
	}

	/**
	 * A body that is not JSON, also a body of another content type such as a form, that lacks a value, or that has a
	 * value longer than {@value LoginController#MAX_LENGTH} characters. The log line names no value of the body: the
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
	 *                      {@value LoginController#MAX_LENGTH} characters, a bound for the body that core reads
	 * @param code          the TOTP code of the authenticator app, at most {@value LoginController#MAX_LENGTH}
	 *                      characters; {@link #toString()} shows neither value
	 */
	record TotpLoginRequest(@NotNull @Size(max = LoginController.MAX_LENGTH) String totpChallenge,
			@NotNull @Size(max = LoginController.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpLoginRequest[totpChallenge=****, code=****]";
		}

	}

}
