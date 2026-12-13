package io.opencelium.core.auth.totp;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.AuthError;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.auth.session.TokenResponse;
import io.opencelium.core.config.ApiPath;

/**
 * The HTTP endpoints of TOTP. Each endpoint makes 1 call of {@link TotpService}, which holds the rules, and changes the
 * result into a response. {@link TotpRefusals} gives the error response of a refusal, and {@link TotpBodyAdvice}
 * refuses a body that is not valid.
 * <p>
 * The end of a login is open (see {@link TotpConfig}): the session starts only after the code. The other endpoints act
 * for the user of the session JWT of the request.
 */
@RestController
@Tag(name = "TOTP", description = "The second factor of a local login: the setup of TOTP, the end of a login with"
		+ " TOTP and the end of TOTP.")
final class TotpController {

	private static final String BASE = ApiPath.PREFIX + "/auth/totp";

	static final String SETUP_PATH = BASE + "/setup";

	static final String CONFIRM_PATH = BASE + "/confirm";

	static final String LOGIN_PATH = BASE + "/login";

	static final String DISABLE_PATH = BASE + "/disable";

	private final TotpService totp;

	TotpController(TotpService totp) {
		this.totp = totp;
	}

	/** Spring Security gives the response {@code Cache-Control: no-store}, so no cache keeps the TOTP secret. */
	@PostMapping(SETUP_PATH)
	@Operation(summary = "Start a TOTP setup",
			description = "Makes a new TOTP secret for the current OpenCelium user. TOTP is on only after the"
					+ " confirmation with a TOTP code. A new start replaces a setup that is not confirmed.")
	@ApiResponse(responseCode = "200", description = "The new TOTP secret. The response has the header Cache-Control:"
			+ " no-store.", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = TotpSetupResponse.class)))
	@ApiResponse(responseCode = "401", description = "session-ended: the OpenCelium user does not exist any more.")
	@ApiResponse(responseCode = "409", description = "totp-not-available: the OpenCelium user cannot have TOTP, for"
			+ " example a user with an OIDC link, a user without a password in core, or each user in the cloud mode."
			+ " totp-on: the OpenCelium user has TOTP on.")
	ResponseEntity<?> setup(@AuthenticationPrincipal UserPrincipal principal) {
		return switch (totp.startSetup(principal)) {
			case TotpSetupResult.Started started -> ResponseEntity.ok(TotpSetupResponse.of(started.secret()));
			case TotpSetupResult.Refused refused -> TotpRefusals.response(SETUP_PATH, refused.refusal(),
					refused.reason());
		};
	}

	/** The only response that shows the recovery codes, so it says that no cache keeps it. */
	@PostMapping(CONFIRM_PATH)
	@Operation(summary = "Confirm a TOTP setup",
			description = "Turns TOTP on with a TOTP code of the TOTP secret of the setup, and gives the recovery"
					+ " codes. This is the only response that shows the recovery codes.")
	@ApiResponse(responseCode = "200", description = "TOTP is on. The response has the header Cache-Control:"
			+ " no-store.", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = TotpConfirmResponse.class)))
	@ApiResponse(responseCode = "400", description = "invalid-totp-code: the TOTP code is not a code of the TOTP secret"
			+ " of the setup. bad-request: the body is not JSON, has more than " + AuthError.MAX_BODY_BYTES
			+ " bytes, or has no TOTP code of at most " + AuthError.MAX_LENGTH + " characters.")
	@ApiResponse(responseCode = "401", description = "session-ended: the OpenCelium user does not exist any more.")
	@ApiResponse(responseCode = "409", description = "no-totp-setup: the OpenCelium user has no setup to confirm.")
	ResponseEntity<?> confirm(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpConfirmRequest request) {
		return switch (totp.confirmSetup(principal, request.code())) {
			case TotpConfirmResult.TurnedOn turnedOn -> ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.body(new TotpConfirmResponse(turnedOn.recoveryCodes()));
			case TotpConfirmResult.Refused refused -> TotpRefusals.response(CONFIRM_PATH, refused.refusal(),
					refused.reason());
		};
	}

	@PostMapping(LOGIN_PATH)
	@Operation(summary = "End a login with TOTP",
			description = "The second step of a login with TOTP: the TOTP challenge of the login and a TOTP code or a"
					+ " recovery code. A correct code starts the session. Core accepts each TOTP code and each"
					+ " recovery code 1 time only. After too many wrong codes, the OpenCelium user cannot use a code"
					+ " for a while.")
	@ApiResponse(responseCode = "200", description = "The code is correct: the tokens of the new session.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = TokenResponse.class)))
	@ApiResponse(responseCode = "400", description = "bad-request: the body is not JSON, or it has no TOTP challenge"
			+ " or no code of at most " + AuthError.MAX_LENGTH + " characters.")
	@ApiResponse(responseCode = "401", description = "invalid-totp-code: the code is not correct, or core accepted it"
			+ " before. The TOTP challenge stays valid. totp-challenge-ended: core does not know the TOTP challenge, it"
			+ " reached its end, a correct code used it, or its OpenCelium user has TOTP off. The HTTP client logs in"
			+ " again with the password.")
	@ApiResponse(responseCode = "403", description = "user-locked: the OpenCelium user is locked. Only a correct code"
			+ " gets this error.")
	@ApiResponse(responseCode = "409", description = "totp-not-available: the cloud mode has no login with TOTP.")
	@ApiResponse(responseCode = "413", description = "body-too-large: the body has more than "
			+ AuthError.MAX_BODY_BYTES + " bytes.")
	@ApiResponse(responseCode = "415", description = "unsupported-media-type: the body is a multipart body.")
	@ApiResponse(responseCode = "429", description = "totp-blocked: too many wrong codes came. Core compares no code"
			+ " for a while, also a correct one.")
	ResponseEntity<?> login(@Valid @RequestBody TotpLoginRequest request) {
		return switch (totp.login(request.totpChallenge(), request.code())) {
			case TotpLoginResult.SessionStarted started -> ResponseEntity.ok(TokenResponse.of(started.tokens()));
			case TotpLoginResult.Refused refused -> TotpRefusals.response(LOGIN_PATH, refused.refusal(),
					refused.reason());
		};
	}

	@PostMapping(DISABLE_PATH)
	@Operation(summary = "End TOTP",
			description = "Turns TOTP off for the current OpenCelium user with the password and a TOTP code or a"
					+ " recovery code. A wrong password and a wrong code get the same error.")
	@ApiResponse(responseCode = "204", description = "TOTP is off, and the OpenCelium user has no TOTP data any more.")
	@ApiResponse(responseCode = "400", description = "invalid-credentials: the password or the code is not correct,"
			+ " or core accepted the code before. TOTP stays on. bad-request: the body is not JSON, has more than "
			+ AuthError.MAX_BODY_BYTES + " bytes, or has no password or no code of at most " + AuthError.MAX_LENGTH
			+ " characters.")
	@ApiResponse(responseCode = "401", description = "session-ended: the OpenCelium user does not exist any more.")
	@ApiResponse(responseCode = "409", description = "totp-off: the OpenCelium user has no TOTP on.")
	@ApiResponse(responseCode = "429", description = "totp-blocked: too many wrong codes came. Core compares no code"
			+ " for a while, also a correct one.")
	ResponseEntity<?> disable(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpDisableRequest request) {
		return switch (totp.turnOff(principal, request.password(), request.code())) {
			case TotpDisableResult.TurnedOff _ -> ResponseEntity.noContent().build();
			case TotpDisableResult.Refused refused -> TotpRefusals.response(DISABLE_PATH, refused.refusal(),
					refused.reason());
		};
	}

}
