package io.opencelium.core.auth.totp;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.secrets.NewTotpSecret;

/**
 * The endpoint of the start of the TOTP setup of the current OpenCelium user: the user of the session JWT of the
 * request. The TOTP service starts the setup ({@link TotpService#startSetup}). The response holds a new TOTP secret as
 * text and as an otpauth URI. It is the only response that shows the TOTP secret, so the response is not cached: Spring
 * Security gives each response the header {@code Cache-Control: no-store}. A refused request gets an error response
 * with a code ({@link AuthError}), and the TOTP data of the user stays:
 * <ul>
 * <li>A user with TOTP on gets {@code totp-on}.</li>
 * <li>A user with an OIDC link, a user without a password in core, and each user in the cloud mode get
 * {@code totp-not-available}: the setup is for a local OpenCelium user only.</li>
 * <li>A user that does not exist any more gets {@code session-ended}, as for the current user.</li>
 * </ul>
 * The log gets 1 line for each refused request, with the ID of the user, and never a TOTP secret: no body of this
 * endpoint is written to the log, because the {@code toString} of the response holds no value.
 */
@RestController
final class TotpSetupController {

	static final String PATH = "/api/auth/totp/setup";

	private static final Log log = LogFactory.getLog(TotpSetupController.class);

	private final TotpService totp;

	TotpSetupController(TotpService totp) {
		this.totp = totp;
	}

	/** @throws IllegalStateException when each try finds other TOTP data of the user than the one before it */
	@PostMapping(PATH)
	ResponseEntity<?> setup(@AuthenticationPrincipal UserPrincipal principal) {
		return switch (totp.startSetup(principal)) {
			case TotpSetupResult.Started started -> ResponseEntity.ok(TotpSetupResponse.of(started.secret()));
			case TotpSetupResult.Refused refused -> refuse(refused);
		};
	}

	/** The error response of each refusal, and the log line with the reason of the TOTP service. */
	private static ResponseEntity<ProblemDetail> refuse(TotpSetupResult.Refused refused) {
		AuthError error = switch (refused.refusal()) {
			case TOTP_NOT_AVAILABLE -> AuthError.TOTP_NOT_AVAILABLE;
			case USER_DELETED -> AuthError.SESSION_ENDED;
			case TOTP_ON -> AuthError.TOTP_ON;
		};
		log.info("A TOTP setup was refused with the code " + error.code() + ": " + refused.reason() + ".");
		return error.response();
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
