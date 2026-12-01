package io.opencelium.core.auth.totp;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;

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

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.LoginController;
import io.opencelium.core.auth.session.UserPrincipal;
import io.opencelium.core.secrets.TotpCodes;
import io.opencelium.core.user.UserDocument;
import io.opencelium.core.user.UserService;

/**
 * The confirmation of the TOTP setup of the current OpenCelium user with a TOTP code: the user of the session JWT of
 * the request. A TOTP code of the TOTP secret of the setup turns on TOTP, and the response holds 10 new recovery codes.
 * It is the only response that shows them, so the response is not cached, and no body of this endpoint is written to
 * the log: the {@code toString} of the request and of the response holds no value. Core keeps each recovery code as a
 * secret of the tenant, and the user document names these secrets and holds no recovery code.
 * <p>
 * The time step of the accepted TOTP code goes into the user document in the same update that turns on TOTP, so that
 * the same TOTP code is not accepted again at a login. The update turns on TOTP only while the user document still
 * holds the unconfirmed setup with the TOTP secret that the code was compared with, so of 2 confirmations at the same
 * time only 1 turns on TOTP, and the other gets its answer from the new state of the user. A second setup of the same
 * user at the same time can replace the TOTP secret, and delete it, between the read of the user and the comparison;
 * the confirmation then reads the user again and compares the code with the new TOTP secret. A refused confirmation
 * gets an error response with a code ({@link AuthError}) and changes nothing; the setup stays and a new try is
 * possible:
 * <ul>
 * <li>A user without an unconfirmed setup, also a user with TOTP on, gets {@code no-totp-setup}.</li>
 * <li>A TOTP code that is wrong for the TOTP secret of the setup gets {@code invalid-totp-code}, with the status code
 * 400: a 401 means a session JWT that is not valid.</li>
 * <li>A body that is not JSON, without a TOTP code, or with a TOTP code longer than
 * {@value LoginController#MAX_LENGTH} characters gets {@code bad-request}. A TOTP code of another form than 6 digits,
 * up to that length, gets {@code invalid-totp-code}.</li>
 * <li>A user that does not exist any more gets {@code session-ended}, as for the current user.</li>
 * </ul>
 * The log gets 1 line for each refused request, with the ID of the user and never a TOTP code, a recovery code or a
 * TOTP secret.
 */
@RestController
final class TotpConfirmController {

	static final String PATH = "/api/auth/totp/confirm";

	/**
	 * How often the confirmation is tried again when another request changed the TOTP data of the user after the read,
	 * for example a second confirmation of the same user at the same time. Each try reads the user again.
	 */
	private static final int CONFIRM_ATTEMPTS = 3;

	private static final Log log = LogFactory.getLog(TotpConfirmController.class);

	private final UserService users;

	private final TotpCodes totpCodes;

	private final RecoveryCodes recoveryCodes;

	private final SecretProvider secrets;

	private final Clock clock;

	TotpConfirmController(UserService users, TotpCodes totpCodes, RecoveryCodes recoveryCodes, SecretProvider secrets,
			Clock clock) {
		this.users = users;
		this.totpCodes = totpCodes;
		this.recoveryCodes = recoveryCodes;
		this.secrets = secrets;
		this.clock = clock;
	}

	/**
	 * @throws TotpRefusedException  when the user has no unconfirmed setup, the TOTP code is wrong, or the user does not
	 *                               exist any more; {@link #refuse} gives the response
	 * @throws IllegalStateException when each try finds other TOTP data of the user than the one before it
	 */
	@PostMapping(PATH)
	ResponseEntity<TotpConfirmResponse> confirm(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpConfirmRequest request) {
		for (int attempt = 0; attempt < CONFIRM_ATTEMPTS; attempt++) {
			UserDocument user = users.findById(principal.userId())
				.orElseThrow(() -> new TotpRefusedException(AuthError.SESSION_ENDED, "the OpenCelium user "
						+ principal.userId() + " of the session " + principal.sessionId() + " does not exist"));
			UserDocument.Totp totp = user.totp();
			if (totp == null || totp.state() != UserDocument.TotpState.SETUP) {
				throw new TotpRefusedException(AuthError.NO_TOTP_SETUP,
						"the OpenCelium user " + user.id() + " has no unconfirmed TOTP setup");
			}
			OptionalLong timeStep;
			try {
				timeStep = totpCodes.acceptedTimeStep(totp.secret(), request.code(), clock.instant());
			}
			catch (IllegalStateException ex) {
				// The secret storage stops with this type for a secret that does not exist: a second setup replaced
				// the TOTP secret after the read and deleted it. Another cause stays an error.
				if (setupChanged(user.id(), totp.secret())) {
					continue;
				}
				throw ex;
			}
			if (timeStep.isEmpty()) {
				throw new TotpRefusedException(AuthError.INVALID_TOTP_CODE,
						"the TOTP code of the OpenCelium user " + user.id() + " is not correct");
			}
			List<String> codes = recoveryCodes.generate();
			if (turnOn(principal.tenantId(), user.id(), totp.secret(), codes, timeStep.getAsLong())) {
				return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new TotpConfirmResponse(codes));
			}
		}
		throw new IllegalStateException("The TOTP confirmation of the OpenCelium user " + principal.userId()
				+ " did not finish after " + CONFIRM_ATTEMPTS + " attempts: the user changed on each attempt.");
	}

	@ExceptionHandler(TotpRefusedException.class)
	ResponseEntity<ProblemDetail> refuse(TotpRefusedException refusal) {
		logRefusal(refusal.error(), refusal.getMessage());
		return refusal.error().response();
	}

	/**
	 * A body that is not JSON, also a body of another content type, without a TOTP code, or with a TOTP code longer
	 * than {@value LoginController#MAX_LENGTH} characters. The log line names no value of the body: the default handler
	 * of Spring logs these errors with the refused value, and the value is a TOTP code.
	 */
	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
			HttpMediaTypeNotSupportedException.class})
	ResponseEntity<ProblemDetail> refuseTheBody() {
		logRefusal(AuthError.BAD_TOTP_REQUEST, "the body is not valid");
		return AuthError.BAD_TOTP_REQUEST.response();
	}

	/**
	 * Keeps each recovery code as a secret of the tenant, and turns on TOTP with their secret references. The secrets
	 * are deleted when the update did not change the user, and when a secret failed to store.
	 * <p>
	 * An update that stops with an error can have changed the user before the error, so its secrets stay: a delete
	 * would leave a user with references to secrets that do not exist. A secret without a reference holds no plaintext
	 * and gives access to nothing.
	 *
	 * @param codes the new recovery codes
	 * @return whether TOTP is on now; false when the user changed since the read
	 */
	private boolean turnOn(TenantId tenant, String userId, SecretReference setupSecret, List<String> codes,
			long timeStep) {
		List<SecretReference> references = new ArrayList<>(codes.size());
		boolean stored = false;
		try {
			for (String code : codes) {
				references.add(store(tenant, code));
			}
			stored = true;
		}
		finally {
			if (!stored) {
				deleteQuietly(references);
			}
		}
		if (users.turnOnTotp(userId, setupSecret, references, timeStep)) {
			return true;
		}
		deleteQuietly(references);
		return false;
	}

	/**
	 * Whether the user no longer holds the unconfirmed setup with this TOTP secret: it holds another setup, TOTP is on,
	 * or the user does not exist. The next try of the confirmation reads the user again and answers for that state.
	 */
	private boolean setupChanged(String userId, SecretReference setupSecret) {
		return users.findById(userId)
			.map(user -> user.totp() == null || user.totp().state() != UserDocument.TotpState.SETUP
					|| !setupSecret.equals(user.totp().secret()))
			.orElse(true);
	}

	/** Keeps the digits of the recovery code as the plaintext of a secret of the tenant, and zeroes the bytes. */
	private SecretReference store(TenantId tenant, String code) {
		byte[] plaintext = code.getBytes(StandardCharsets.US_ASCII);
		try {
			return secrets.store(tenant, plaintext);
		}
		finally {
			Arrays.fill(plaintext, (byte) 0);
		}
	}

	/**
	 * Deletes secrets that no user document holds. The confirmation does not fail when a delete fails: the log names
	 * the reference of the left-over ciphertext, which holds no plaintext.
	 */
	private void deleteQuietly(List<SecretReference> references) {
		for (SecretReference reference : references) {
			try {
				secrets.delete(reference);
			}
			catch (RuntimeException ex) {
				log.warn("The recovery code secret " + reference + " did not delete; its ciphertext stays without a"
						+ " reference.", ex);
			}
		}
	}

	private static void logRefusal(AuthError error, String reason) {
		log.info("A TOTP confirmation was refused with the code " + error.code() + ": " + reason + ".");
	}

	/**
	 * @param code the TOTP code of the authenticator app, at most {@value LoginController#MAX_LENGTH} characters, a
	 *             bound for the body that core reads; {@link #toString()} does not show it
	 */
	record TotpConfirmRequest(@NotNull @Size(max = LoginController.MAX_LENGTH) String code) {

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
