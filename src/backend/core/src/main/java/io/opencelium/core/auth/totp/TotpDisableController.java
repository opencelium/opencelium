package io.opencelium.core.auth.totp;

import java.nio.CharBuffer;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.LoginController;
import io.opencelium.core.auth.session.UserPrincipal;
import io.opencelium.core.secrets.TotpCodes;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.TotpBlock;
import io.opencelium.core.user.UserDocument;
import io.opencelium.core.user.UserService;

/**
 * The end of TOTP of the current OpenCelium user: the user of the session JWT of the request gives its password and a
 * code, a TOTP code of the authenticator app or a recovery code, and core deletes the TOTP data of the user, which are
 * the TOTP secret and each unused recovery code. The response has the status code 204 and no body. A code of 10 digits
 * is a recovery code; each other code is a TOTP code, and a TOTP code that is not 6 digits is a wrong one. The steps run
 * in this order, and each refusal gets an error response with a code ({@link AuthError}) and keeps TOTP on:
 * <ol>
 * <li>A user that does not exist any more gets {@code session-ended}. A user without TOTP on, also a user with an
 * unconfirmed setup, gets {@code totp-off}.</li>
 * <li>A password that is not the password of the user gets {@code invalid-credentials}, before core takes an attempt: a
 * request without the password does not use the code and does not count for the TOTP block, so a person who has only a
 * session JWT cannot block the user.</li>
 * <li>Core takes an attempt in the TOTP block of the user, before it compares the code, as the end of a login does. A
 * request gets no attempt during a block, and when the count is at the limit of the setting
 * {@value TotpConfig#MAX_WRONG_CODES}, which starts a block. It gets {@code totp-blocked}, for each code, also a correct
 * one, and core compares no code and uses no recovery code. The wrong codes of the logins with TOTP on and of the ends
 * of TOTP count together.</li>
 * <li>A wrong code gets {@code invalid-credentials}. The wrong code of the attempt that reached the limit starts the
 * block and gets {@code totp-blocked} instead. A code is wrong when it is none of these:
 * <ul>
 * <li>A TOTP code that is correct for the TOTP secret of the user, and that core did not accept before. A TOTP code of a
 * time step that is not later than the last accepted one is a TOTP code that core accepted before.</li>
 * <li>A recovery code that the user has not used. A recovery code of another user is a wrong code.</li>
 * </ul>
 * A correct code whose update then refuses it, for example because another request turned TOTP off first, is a wrong
 * code with the attempt that the request holds.</li>
 * <li>A correct code deletes the TOTP data in 1 conditional update of the user, which also needs the same TOTP secret
 * as the comparison, no TOTP block, and a time step that core did not accept before or a recovery code that is still
 * unused. Then core deletes the secrets of the TOTP data that it read. The user document holds no TOTP block any more,
 * so a new TOTP setup starts with a count of 0.</li>
 * </ol>
 * A body that is not JSON, that lacks a value, or that has a value longer than {@value LoginController#MAX_LENGTH}
 * characters gets {@code bad-request}. The log gets 1 line for each refused request, with the ID of the user and never a
 * password, a code, a recovery code or a TOTP secret: no body of this endpoint is written to the log, because the
 * {@code toString} of the request holds no value.
 */
@RestController
final class TotpDisableController {

	static final String PATH = "/api/auth/totp/disable";

	private static final Log log = LogFactory.getLog(TotpDisableController.class);

	private final UserService users;

	private final TotpCodes totpCodes;

	private final RecoveryCodeLookup recoveryCodes;

	private final SecretProvider secrets;

	private final SettingReader settings;

	private final PasswordEncoder passwordEncoder;

	private final Clock clock;

	TotpDisableController(UserService users, TotpCodes totpCodes, RecoveryCodeLookup recoveryCodes,
			SecretProvider secrets, SettingReader settings, PasswordEncoder passwordEncoder, Clock clock) {
		this.users = users;
		this.totpCodes = totpCodes;
		this.recoveryCodes = recoveryCodes;
		this.secrets = secrets;
		this.settings = settings;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
	}

	/**
	 * @throws TotpRefusedException  when the user does not exist any more, TOTP is off, the password or the code is not
	 *                               correct, or the TOTP block refuses the code; {@link #refuse} gives the response
	 * @throws IllegalStateException when the requests that run at the same time change the TOTP block of the user on
	 *                               each try for an attempt
	 */
	@PostMapping(PATH)
	ResponseEntity<Void> disable(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpDisableRequest request) {
		UserDocument user = users.findById(principal.userId())
			.orElseThrow(() -> new TotpRefusedException(AuthError.SESSION_ENDED, "the OpenCelium user "
					+ principal.userId() + " of the session " + principal.sessionId() + " does not exist"));
		if (!user.isTotpOn()) {
			throw new TotpRefusedException(AuthError.TOTP_OFF, "the OpenCelium user " + user.id() + " has TOTP off");
		}
		if (!passwordMatches(user, request.password())) {
			throw new TotpRefusedException(AuthError.INVALID_DISABLE_CREDENTIALS,
					"the password of the OpenCelium user " + user.id() + " is not correct");
		}
		int limit = settings.integer(TotpConfig.MAX_WRONG_CODES);
		TotpBlock attempt = takeAttempt(user, limit).orElseThrow(() -> new TotpRefusedException(AuthError.TOTP_BLOCKED,
				"the TOTP block of the OpenCelium user " + user.id() + " refuses the code"));
		var disable = new CodeDisable(user, request.code(), attempt, limit);
		if (RecoveryCodes.hasTheForm(request.code())) {
			turnOffWithRecoveryCode(disable);
		}
		else {
			turnOffWithTotpCode(disable);
		}
		deleteQuietly(user.totp());
		return ResponseEntity.noContent().build();
	}

	/** Compares the password with the password hash of the user, and zeroes the characters that it copied. */
	private boolean passwordMatches(UserDocument user, String password) {
		char[] given = password.toCharArray();
		try {
			return passwordEncoder.matches(CharBuffer.wrap(given), user.passwordHash());
		}
		finally {
			Arrays.fill(given, '\0');
		}
	}

	/** The attempt of the user before the comparison of the code; empty when the user has none. */
	private Optional<TotpBlock> takeAttempt(UserDocument user, int limit) {
		try {
			return users.takeTotpAttempt(user.id(), limit);
		}
		catch (NoSuchElementException ex) {
			throw new TotpRefusedException(AuthError.TOTP_OFF,
					"the OpenCelium user " + user.id() + " does not exist or turned TOTP off");
		}
	}

	private void turnOffWithTotpCode(CodeDisable disable) {
		UserDocument user = disable.user();
		OptionalLong timeStep = acceptedTimeStep(user, disable.code());
		if (timeStep.isEmpty()) {
			throw wrongCode(disable, "the TOTP code of the OpenCelium user " + user.id() + " is not correct");
		}
		if (!users.turnOffTotpWithTimeStep(user.id(), user.totp().secret(), timeStep.getAsLong())) {
			throw wrongCode(disable, "the TOTP code of the OpenCelium user " + user.id()
					+ " was accepted before, the TOTP data changed, or the TOTP block started");
		}
	}

	private void turnOffWithRecoveryCode(CodeDisable disable) {
		UserDocument user = disable.user();
		SecretReference recoveryCode = recoveryCodes.unusedRecoveryCode(user, disable.code())
			.orElseThrow(() -> wrongCode(disable,
					"the recovery code of the OpenCelium user " + user.id() + " is not correct or was used"));
		if (!users.turnOffTotpWithRecoveryCode(user.id(), user.totp().secret(), recoveryCode)) {
			throw wrongCode(disable, "another request used the recovery code of the OpenCelium user " + user.id()
					+ " first, the TOTP data changed, or the TOTP block started");
		}
	}

	/**
	 * The time step whose TOTP code is the code, as {@link TotpCodes#acceptedTimeStep} gives it. The secret storage stops
	 * with an {@link IllegalStateException} for a secret that does not exist: another request turned TOTP off after the
	 * read and deleted the TOTP secret, and then the code is a wrong one. Another cause of that error stays an error.
	 */
	private OptionalLong acceptedTimeStep(UserDocument user, String code) {
		try {
			return totpCodes.acceptedTimeStep(user.totp().secret(), code, clock.instant());
		}
		catch (IllegalStateException ex) {
			if (users.holdsTotpSecret(user.id(), user.totp().secret())) {
				throw ex;
			}
			return OptionalLong.empty();
		}
	}

	/**
	 * The refusal for a wrong code: the attempt of the request already counts, so the wrong code gets the response of the
	 * block only when its attempt reached the limit, and then it also starts the block.
	 */
	private TotpRefusedException wrongCode(CodeDisable disable, String reason) {
		boolean blocked = users.endTotpAttemptWithWrongCode(disable.user().id(), disable.attempt(), disable.limit());
		return blocked ? new TotpRefusedException(AuthError.TOTP_BLOCKED, reason + "; the TOTP block started")
				: new TotpRefusedException(AuthError.INVALID_DISABLE_CREDENTIALS, reason);
	}

	/**
	 * Deletes the secrets of the TOTP data that the read of the user held: the TOTP secret and each recovery code that was
	 * unused then. A recovery code that a login used meanwhile has no secret any more, and a delete of a secret that does
	 * not exist changes nothing. The request does not fail when a delete fails: the log names the reference of the
	 * left-over ciphertext, which holds no plaintext.
	 */
	private void deleteQuietly(UserDocument.Totp totp) {
		List<SecretReference> references = new ArrayList<>(totp.recoveryCodes());
		references.add(totp.secret());
		for (SecretReference reference : references) {
			try {
				secrets.delete(reference);
			}
			catch (RuntimeException ex) {
				log.warn("The secret " + reference + " of the TOTP data did not delete; its ciphertext stays without a"
						+ " reference.", ex);
			}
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
	 * The state of 1 request after its attempt: the code is sensitive, so {@link #toString()} shows none of the values.
	 *
	 * @param user    the user of the session, with TOTP on
	 * @param code    the code of the request
	 * @param attempt the state of the TOTP block that holds the attempt of the request
	 * @param limit   the limit of the wrong codes that the request read, for the end of its attempt
	 */
	private record CodeDisable(UserDocument user, String code, TotpBlock attempt, int limit) {

		@Override
		public String toString() {
			return "CodeDisable[user=" + user.id() + "]";
		}

	}

	/**
	 * @param password the password of the current user, at most {@value LoginController#MAX_LENGTH} characters, a bound
	 *                 for the hash that core computes
	 * @param code     a TOTP code of the authenticator app or a recovery code, at most {@value LoginController#MAX_LENGTH}
	 *                 characters; {@link #toString()} shows neither value
	 */
	record TotpDisableRequest(@NotNull @Size(max = LoginController.MAX_LENGTH) String password,
			@NotNull @Size(max = LoginController.MAX_LENGTH) String code) {

		@Override
		public String toString() {
			return "TotpDisableRequest[password=****, code=****]";
		}

	}

}
