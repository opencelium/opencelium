package io.opencelium.core.auth.totp;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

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
	ResponseEntity<?> setup(@AuthenticationPrincipal UserPrincipal principal) {
		return switch (totp.startSetup(principal)) {
			case TotpSetupResult.Started started -> ResponseEntity.ok(TotpSetupResponse.of(started.secret()));
			case TotpSetupResult.Refused refused -> TotpRefusals.response(SETUP_PATH, refused.refusal(),
					refused.reason());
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
			case TotpConfirmResult.Refused refused -> TotpRefusals.response(CONFIRM_PATH, refused.refusal(),
					refused.reason());
		};
	}

	@PostMapping(LOGIN_PATH)
	ResponseEntity<?> login(@Valid @RequestBody TotpLoginRequest request) {
		return switch (totp.login(request.totpChallenge(), request.code())) {
			case TotpLoginResult.SessionStarted started -> ResponseEntity.ok(TokenResponse.of(started.tokens()));
			case TotpLoginResult.Refused refused -> TotpRefusals.response(LOGIN_PATH, refused.refusal(),
					refused.reason());
		};
	}

	@PostMapping(DISABLE_PATH)
	ResponseEntity<?> disable(@AuthenticationPrincipal UserPrincipal principal,
			@Valid @RequestBody TotpDisableRequest request) {
		return switch (totp.turnOff(principal, request.password(), request.code())) {
			case TotpDisableResult.TurnedOff _ -> ResponseEntity.noContent().build();
			case TotpDisableResult.Refused refused -> TotpRefusals.response(DISABLE_PATH, refused.refusal(),
					refused.reason());
		};
	}

}
