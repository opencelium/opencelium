package io.opencelium.core.auth;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The confirmation of the TOTP setup of the current OpenCelium user with a TOTP code: a correct TOTP code turns on
 * TOTP, and the response holds the new recovery codes.
 */
@RestController
final class TotpConfirmController {

	static final String PATH = "/api/auth/totp/confirm";

	@PostMapping(PATH)
	ResponseEntity<TotpConfirmResponse> confirm(@AuthenticationPrincipal UserPrincipal principal,
			@RequestBody TotpConfirmRequest request) {
		throw new UnsupportedOperationException("not implemented yet");
	}

	/** @param code the TOTP code of the authenticator app */
	record TotpConfirmRequest(String code) {

	}

	/** @param recoveryCodes the new recovery codes */
	record TotpConfirmResponse(List<String> recoveryCodes) {

	}

}
