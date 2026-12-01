package io.opencelium.core.auth;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The end of TOTP of the current OpenCelium user: the user of the session JWT of the request turns off TOTP with its
 * password and a TOTP code or a recovery code, and core deletes the TOTP data of the user.
 */
@RestController
final class TotpDisableController {

	static final String PATH = "/api/auth/totp/disable";

	@PostMapping(PATH)
	ResponseEntity<Void> disable(@AuthenticationPrincipal UserPrincipal principal,
			@RequestBody TotpDisableRequest request) {
		throw new UnsupportedOperationException("The end of TOTP is not implemented yet.");
	}

	/**
	 * @param password the password of the current user
	 * @param code     a TOTP code of the authenticator app or a recovery code
	 */
	record TotpDisableRequest(String password, String code) {

	}

}
