package io.opencelium.core.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Arrays;
import java.util.NoSuchElementException;
import java.util.Optional;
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

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.secrets.TotpCodes;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.TotpBlock;
import io.opencelium.core.user.UserDocument;
import io.opencelium.core.user.UserService;

/**
 * The end of a login with TOTP on: the HTTP client gives the TOTP challenge of the login ({@link LoginController}) and a
 * code, a TOTP code of the authenticator app or a recovery code. A correct code that core did not accept before starts
 * a session, and the response holds its session JWT and its refresh token. The endpoint is open and ignores a bearer
 * token, as the login does. A code of 10 digits is a recovery code; each other code is a TOTP code, and a TOTP code that
 * is not 6 digits is a wrong one. The steps run in this order, and each refusal gets an error response with a code
 * ({@link AuthError}) and starts no session:
 * <ol>
 * <li>The cloud mode refuses each request with {@code totp-not-available}, before it reads a tenant document.</li>
 * <li>A TOTP challenge that core does not know, that reached its end, or whose user does not exist or has TOTP off
 * any more gets {@code totp-challenge-ended}. The HTTP client logs in again with the password; no other error code fits
 * these cases. A user that turned TOTP off after the password must not get a session with a TOTP challenge and no
 * code.</li>
 * <li>Core takes an attempt in the TOTP block of the user, before it compares the code. The attempt counts as a wrong
 * code until a correct code sets the count to 0. A request gets no attempt during a block, and when the count is at the
 * limit of the setting {@value TotpConfig#MAX_WRONG_CODES}, which starts a block. It gets {@code totp-blocked}, for
 * each code, also a correct one, and core compares no code and uses no recovery code. Thus the limit caps the codes
 * that core compares, also when many requests with 1 TOTP challenge run at the same time.</li>
 * <li>A wrong code gets {@code invalid-totp-code} with the status code 401, and the TOTP challenge stays valid, so the
 * person tries again. The wrong code of the attempt that reached the limit starts the block and gets
 * {@code totp-blocked} instead. A code is wrong when it is none of these:
 * <ul>
 * <li>A TOTP code that is correct for the TOTP secret of the user, and that core did not accept before. A TOTP code of
 * a time step that is not later than the last accepted one is a TOTP code that core accepted before. The update that
 * stores the time step also needs the TOTP secret that the code was compared with, so a TOTP code of an old TOTP
 * secret cannot pass after the user got a new one. The same update sets the count of the TOTP block to 0.</li>
 * <li>A recovery code that the user has not used. Core reads each unused recovery code at the moment of the
 * comparison, and it compares them all in constant time. A recovery code that a login used, and a recovery code of
 * another user, are wrong codes. A correct recovery code sets the count of the TOTP block to 0 at once, so that a
 * refusal for another reason, a locked user or a TOTP challenge that another request used, does not leave its attempt
 * counted as a wrong code.</li>
 * </ul>
 * A correct code whose update then refuses it, for example because another request used it first, is a wrong code
 * with the attempt that the request holds.</li>
 * <li>A locked user gets {@code user-locked}, only after a correct code, so that a wrong code does not learn that the
 * user is locked. A recovery code that core refuses here stays usable.</li>
 * <li>The TOTP challenge is used in 1 operation of the database. Of 2 requests with 2 correct codes for 1 TOTP
 * challenge, only 1 uses it and starts a session; the other gets {@code totp-challenge-ended}, and its recovery code
 * stays usable.</li>
 * <li>A correct recovery code is used in 1 conditional update of the user, and then core deletes its secret. Of 2
 * requests with the same recovery code, only 1 uses it; the other gets the response of a wrong code.</li>
 * </ol>
 * A body that is not JSON, that lacks a value, or that has a value longer than {@value LoginController#MAX_LENGTH}
 * characters gets {@code bad-request}. The log gets 1 line for each refused request, with the ID of the user when core
 * knows it, and never a TOTP challenge, a code, a recovery code or a token: no body of this endpoint is written to the
 * log, because the {@code toString} of the request holds no value.
 */
@RestController
final class TotpLoginController {

	static final String PATH = "/api/auth/totp/login";

	private static final Log log = LogFactory.getLog(TotpLoginController.class);

	private final DeploymentMode mode;

	private final TotpChallenges challenges;

	private final UserService users;

	private final TotpCodes totpCodes;

	private final SecretProvider secrets;

	private final SettingReader settings;

	private final SessionService sessions;

	private final Clock clock;

	TotpLoginController(OpenCeliumProperties properties, TotpChallenges challenges, UserService users,
			TotpCodes totpCodes, SecretProvider secrets, SettingReader settings, SessionService sessions,
			Clock clock) {
		this.mode = properties.deploymentMode();
		this.challenges = challenges;
		this.users = users;
		this.totpCodes = totpCodes;
		this.secrets = secrets;
		this.settings = settings;
		this.sessions = sessions;
		this.clock = clock;
	}

	/**
	 * @throws TotpRefusedException  when the mode is cloud, the TOTP challenge ended, the user has no attempt left, the
	 *                               code is not correct or not new, the user is locked, or another request used the TOTP
	 *                               challenge first; {@link #refuse} gives the response
	 * @throws IllegalStateException when the requests that run at the same time change the TOTP block of the user on
	 *                               each try for an attempt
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
		int limit = settings.integer(TotpConfig.MAX_WRONG_CODES);
		TotpBlock attempt = takeAttempt(user, limit).orElseThrow(() -> new TotpRefusedException(
				AuthError.TOTP_BLOCKED, "the TOTP block of the OpenCelium user " + user.id() + " refuses the code"));
		var login = new CodeLogin(challenge, user, request.code(), attempt, limit);
		return RecoveryCodes.hasTheForm(request.code()) ? loginWithRecoveryCode(login) : loginWithTotpCode(login);
	}

	/** The attempt of the user before the comparison of the code; empty when the user has none. */
	private Optional<TotpBlock> takeAttempt(UserDocument user, int limit) {
		try {
			return users.takeTotpAttempt(user.id(), limit);
		}
		catch (NoSuchElementException ex) {
			throw new TotpRefusedException(AuthError.TOTP_CHALLENGE_ENDED,
					"the OpenCelium user " + user.id() + " does not exist or turned TOTP off");
		}
	}

	private ResponseEntity<TokenResponse> loginWithTotpCode(CodeLogin login) {
		UserDocument user = login.user();
		OptionalLong timeStep = totpCodes.acceptedTimeStep(user.totp().secret(), login.code(), clock.instant());
		if (timeStep.isEmpty()) {
			throw wrongCode(login, "the TOTP code of the OpenCelium user " + user.id() + " is not correct");
		}
		if (!users.useTotpTimeStep(user.id(), user.totp().secret(), timeStep.getAsLong())) {
			throw wrongCode(login, "the TOTP code of the OpenCelium user " + user.id()
					+ " was accepted before, the TOTP secret changed, or the TOTP block started");
		}
		requireUnlocked(user);
		useChallenge(login.challenge(), user);
		return startSession(user);
	}

	/**
	 * The recovery code stays usable until the login starts the session: a refusal for another reason than the code, a
	 * locked user or a TOTP challenge that another request used first, leaves the secret reference in the user
	 * document, so the checks come before the use. The count of the TOTP block is 0 from the comparison on, as for a
	 * correct TOTP code.
	 */
	private ResponseEntity<TokenResponse> loginWithRecoveryCode(CodeLogin login) {
		UserDocument user = login.user();
		SecretReference recoveryCode = unusedRecoveryCode(user, login.code()).orElseThrow(() -> wrongCode(login,
				"the recovery code of the OpenCelium user " + user.id() + " is not correct or was used"));
		if (!users.resetWrongTotpCodes(user.id())) {
			throw wrongCode(login, "the TOTP block of the OpenCelium user " + user.id()
					+ " started after the recovery code was compared");
		}
		requireUnlocked(user);
		useChallenge(login.challenge(), user);
		if (!users.useRecoveryCode(user.id(), recoveryCode)) {
			throw wrongCode(login, "another request used the recovery code of the OpenCelium user " + user.id()
					+ " first, or the TOTP block started");
		}
		deleteQuietly(recoveryCode);
		return startSession(user);
	}

	/**
	 * The refusal for a wrong code: the attempt of the request already counts, so the wrong code gets the response of the
	 * block only when its attempt reached the limit, and then it also starts the block.
	 */
	private TotpRefusedException wrongCode(CodeLogin login, String reason) {
		boolean blocked = users.endTotpAttemptWithWrongCode(login.user().id(), login.attempt(), login.limit());
		return blocked ? new TotpRefusedException(AuthError.TOTP_BLOCKED, reason + "; the TOTP block started")
				: new TotpRefusedException(AuthError.INVALID_TOTP_LOGIN_CODE, reason);
	}

	private static void requireUnlocked(UserDocument user) {
		if (user.locked()) {
			throw new TotpRefusedException(AuthError.USER_LOCKED, "the OpenCelium user " + user.id() + " is locked");
		}
	}

	private void useChallenge(TotpChallengeRecord challenge, UserDocument user) {
		if (!challenges.use(challenge)) {
			throw new TotpRefusedException(AuthError.TOTP_CHALLENGE_ENDED,
					"another request used the TOTP challenge of the OpenCelium user " + user.id() + " first");
		}
	}

	private ResponseEntity<TokenResponse> startSession(UserDocument user) {
		return ResponseEntity.ok(TokenResponse.of(sessions.start(LoginUser.of(user))));
	}

	/**
	 * The secret reference of the unused recovery code of the user that is the code. Core compares the code with each
	 * unused recovery code, without a stop at a match, so that the time does not show the place of a match. The
	 * recovery code is a random value and no key, so {@link MessageDigest#isEqual} compares the bytes in constant time.
	 */
	private Optional<SecretReference> unusedRecoveryCode(UserDocument user, String code) {
		byte[] given = code.getBytes(StandardCharsets.US_ASCII);
		try {
			SecretReference found = null;
			for (SecretReference reference : user.totp().recoveryCodes()) {
				Optional<byte[]> stored = readRecoveryCode(user.id(), reference);
				if (stored.isPresent()) {
					try {
						if (MessageDigest.isEqual(stored.get(), given)) {
							found = reference;
						}
					}
					finally {
						Arrays.fill(stored.get(), (byte) 0);
					}
				}
			}
			return Optional.ofNullable(found);
		}
		finally {
			Arrays.fill(given, (byte) 0);
		}
	}

	/**
	 * The plaintext of a recovery code of the user that the caller zeroes after use; empty when another login used the
	 * recovery code after the read of the user and deleted its secret. The secret storage stops with an
	 * {@link IllegalStateException} for a secret that does not exist, and another cause of that error stays an error.
	 */
	private Optional<byte[]> readRecoveryCode(String userId, SecretReference reference) {
		try {
			return Optional.of(secrets.read(reference));
		}
		catch (IllegalStateException ex) {
			boolean stillUnused = users.findById(userId)
				.map(user -> user.totp() != null && user.totp().recoveryCodes().contains(reference))
				.orElse(false);
			if (stillUnused) {
				throw ex;
			}
			return Optional.empty();
		}
	}

	/**
	 * Deletes the secret of a recovery code that no user document holds. The login does not fail when the delete
	 * fails: the log names the reference of the left-over ciphertext, which holds no plaintext.
	 */
	private void deleteQuietly(SecretReference reference) {
		try {
			secrets.delete(reference);
		}
		catch (RuntimeException ex) {
			log.warn("The recovery code secret " + reference + " did not delete; its ciphertext stays without a"
					+ " reference.", ex);
		}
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
	 * The state of 1 request after its attempt: the code is sensitive, so {@link #toString()} shows none of the values.
	 *
	 * @param challenge the challenge record of the TOTP challenge
	 * @param user      the user of the TOTP challenge, with TOTP on
	 * @param code      the code of the request
	 * @param attempt   the state of the TOTP block that holds the attempt of the request
	 * @param limit     the limit of the wrong codes that the request read, for the end of its attempt
	 */
	private record CodeLogin(TotpChallengeRecord challenge, UserDocument user, String code, TotpBlock attempt,
			int limit) {

		@Override
		public String toString() {
			return "CodeLogin[user=" + user.id() + "]";
		}

	}

	/**
	 * @param totpChallenge the TOTP challenge that the response of the login gave, at most
	 *                      {@value LoginController#MAX_LENGTH} characters, a bound for the body that core reads
	 * @param code          the TOTP code of the authenticator app or a recovery code, at most
	 *                      {@value LoginController#MAX_LENGTH} characters; {@link #toString()} shows neither value
	 */
	record TotpLoginRequest(@NotNull @Size(max = LoginController.MAX_LENGTH) String totpChallenge,
			@NotNull @Size(max = LoginController.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpLoginRequest[totpChallenge=****, code=****]";
		}

	}

}
