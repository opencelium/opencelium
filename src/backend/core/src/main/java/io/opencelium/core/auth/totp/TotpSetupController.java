package io.opencelium.core.auth.totp;

import java.util.Optional;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.session.UserPrincipal;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.secrets.NewTotpSecret;
import io.opencelium.core.secrets.TotpSecrets;
import io.opencelium.core.user.UserDocument;
import io.opencelium.core.user.UserService;

/**
 * The start of the TOTP setup of the current OpenCelium user: the user of the session JWT of the request. The
 * response holds a new TOTP secret as text and as an otpauth URI. It is the only response that shows the TOTP secret,
 * so the response is not cached: Spring Security gives each response the header {@code Cache-Control: no-store}. A
 * second setup replaces the unconfirmed TOTP secret, and core deletes the replaced secret. A user with TOTP on gets the
 * error response {@code totp-on}, and its TOTP data stays.
 * <p>
 * The setup is for a local OpenCelium user only: a user with an OIDC link, and a user without a password in core,
 * get the error response {@code totp-not-available}. So does each user in the cloud mode, which core refuses before it
 * reads a user. A user that does not exist any more gets the error response {@code session-ended}, as for the current
 * user. The log gets 1 line for each refused request, with the ID of the user, and never a TOTP secret: no body of
 * this endpoint is written to the log, because the {@code toString} of the response holds no value.
 */
@RestController
final class TotpSetupController {

	static final String PATH = "/api/auth/totp/setup";

	/**
	 * How often the setup is tried again when another request changed the TOTP data of the user after the read, for
	 * example a second setup of the same user at the same time. Each try reads the user again.
	 */
	private static final int SETUP_ATTEMPTS = 3;

	private static final Log log = LogFactory.getLog(TotpSetupController.class);

	private final DeploymentMode mode;

	private final UserService users;

	private final TotpSecrets totpSecrets;

	private final SecretProvider secrets;

	TotpSetupController(OpenCeliumProperties properties, UserService users, TotpSecrets totpSecrets,
			SecretProvider secrets) {
		this.mode = properties.deploymentMode();
		this.users = users;
		this.totpSecrets = totpSecrets;
		this.secrets = secrets;
	}

	/**
	 * @throws TotpRefusedException  when the setup is not available for the user, TOTP is on for the user, or the user
	 *                               does not exist any more; {@link #refuse} gives the response
	 * @throws IllegalStateException when each try finds other TOTP data of the user than the one before it
	 */
	@PostMapping(PATH)
	ResponseEntity<TotpSetupResponse> setup(@AuthenticationPrincipal UserPrincipal principal) {
		if (mode == DeploymentMode.CLOUD) {
			throw new TotpRefusedException(AuthError.TOTP_NOT_AVAILABLE, "the deployment mode is cloud");
		}
		for (int attempt = 0; attempt < SETUP_ATTEMPTS; attempt++) {
			UserDocument user = users.findById(principal.userId())
				.orElseThrow(() -> new TotpRefusedException(AuthError.SESSION_ENDED, "the OpenCelium user "
						+ principal.userId() + " of the session " + principal.sessionId() + " does not exist"));
			if (!user.isLocal()) {
				throw new TotpRefusedException(AuthError.TOTP_NOT_AVAILABLE,
						"the OpenCelium user " + user.id() + " has an OIDC link or no password in core");
			}
			if (user.isTotpOn()) {
				throw new TotpRefusedException(AuthError.TOTP_ON,
						"the OpenCelium user " + user.id() + " has TOTP on");
			}
			Optional<NewTotpSecret> started = start(principal, user);
			if (started.isPresent()) {
				return ResponseEntity.ok(TotpSetupResponse.of(started.get()));
			}
		}
		throw new IllegalStateException("The TOTP setup of the OpenCelium user " + principal.userId()
				+ " did not start after " + SETUP_ATTEMPTS + " attempts: the user changed on each attempt.");
	}

	@ExceptionHandler(TotpRefusedException.class)
	ResponseEntity<ProblemDetail> refuse(TotpRefusedException refusal) {
		log.info("A TOTP setup was refused with the code " + refusal.error().code() + ": " + refusal.getMessage() + ".");
		return refusal.error().response();
	}

	/**
	 * Makes a new TOTP secret and puts its reference into the user document in place of the unconfirmed one. The
	 * new secret stays only when the update changed the user, and the replaced secret is deleted after that update.
	 *
	 * @return the new TOTP secret, or nothing when the user changed since the read
	 */
	private Optional<NewTotpSecret> start(UserPrincipal principal, UserDocument user) {
		SecretReference replaced = user.totp() == null ? null : user.totp().secret();
		NewTotpSecret created = totpSecrets.create(principal.tenantId(), user.username());
		boolean started = false;
		try {
			started = users.startTotpSetup(user.id(), replaced, created.reference());
		}
		finally {
			if (!started) {
				deleteQuietly(created.reference());
			}
		}
		if (!started) {
			return Optional.empty();
		}
		if (replaced != null) {
			deleteQuietly(replaced);
		}
		return Optional.of(created);
	}

	/**
	 * Deletes a secret that no user document holds any more. The setup does not fail when the delete fails: the log
	 * names the reference of the left-over ciphertext, which holds no plaintext.
	 */
	private void deleteQuietly(SecretReference reference) {
		try {
			secrets.delete(reference);
		}
		catch (RuntimeException ex) {
			log.warn("The TOTP secret " + reference + " did not delete; its ciphertext stays without a reference.", ex);
		}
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

}
