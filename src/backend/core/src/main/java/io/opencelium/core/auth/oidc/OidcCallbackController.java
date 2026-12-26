package io.opencelium.core.auth.oidc;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The redirect URI of an OIDC provider: the IdP sends the browser here with its answer to a login. Core redirects the
 * browser to the login page of the frontend, with the login code of the new session or with an error code after the
 * {@code #}. The target is a path of the origin of core without a host, nothing of the request changes it, and the
 * redirect has no body.
 */
@RestController
@Tag(name = OidcApiDocs.TAG)
class OidcCallbackController {

	private final OidcLoginCompletion completion;

	OidcCallbackController(OidcLoginCompletion completion) {
		this.completion = completion;
	}

	@GetMapping(OidcLoginController.CALLBACK_PATH)
	@Operation(summary = "Take the answer of the IdP to an OIDC login",
			description = "The redirect URI of the OIDC provider: the IdP sends the browser here with its answer. Core"
					+ " redirects the browser to the login page of the frontend, " + OidcLoginError.FRONTEND_PATH
					+ ", with the login code of the new session after the #, for example #code=<login code>, or with"
					+ " an error code, for example #error=login-expired. The exchange of the login code gives the"
					+ " tokens of the session. The redirect has no body.")
	@ApiResponse(responseCode = "302", description = "The header Location is the login page of the frontend with the"
			+ " login code, or with 1 of these error codes. unknown-provider: no OIDC provider has the provider ID, or"
			+ " the deployment mode is the cloud mode. login-expired: the answer names no started login of the OIDC"
			+ " provider, for example a wrong state, a second or a late answer, or an old login that core removed because"
			+ " too many newer logins started. The person can start the login again. idp-error: the IdP answered with an"
			+ " error, or it gave no discovery document or no ID token. idp-busy: core lets a limited number of OIDC"
			+ " logins wait for an IdP at the same time. This login got no place in 5 seconds, or too many logins wait"
			+ " for a place already. The person can start the login again later. invalid-id-token: the ID token has a wrong"
			+ " issuer, audience, signature or nonce, or it expired. user-locked: the OpenCelium user of the ID token"
			+ " is locked. email-taken: core must make an OpenCelium user with the verified email of the ID token, and"
			+ " another OpenCelium user has that email.")
	ResponseEntity<Void> callback(
			@Parameter(description = "The provider ID of the OIDC provider.") @PathVariable("providerId")
			String providerId,
			@Parameter(description = "The state of the started login, from the IdP.")
			@RequestParam(name = "state", required = false) String state,
			@Parameter(description = "The authorization code of the IdP, when the login at the IdP succeeded.")
			@RequestParam(name = "code", required = false) String code,
			@Parameter(description = "The error code of the IdP, when the login at the IdP failed.")
			@RequestParam(name = "error", required = false) String error, HttpServletRequest request) {
		OidcLoginOutcome outcome = completion.complete(providerId, state, code, error,
				OidcLoginController.redirectUri(request, providerId));
		return ResponseEntity.status(HttpStatus.FOUND).location(outcome.target()).build();
	}

}
