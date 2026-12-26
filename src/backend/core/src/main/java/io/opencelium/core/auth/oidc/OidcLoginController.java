package io.opencelium.core.auth.oidc;

import java.time.Clock;
import java.util.Optional;
import java.util.regex.Pattern;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.shared.LoginPlaces;
import io.opencelium.core.auth.shared.LoginPlacesBusyException;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.settings.SettingReader;

/**
 * The start of an OIDC login: the browser opens the login of an OIDC provider with the SHA-256 hash of the login
 * verifier of the HTTP client, and core redirects it to the login page of the IdP. Core keeps 1 login record for each
 * started login, up to a limit ({@link OidcStartedLogins}). An error redirects the browser to the login page of the
 * frontend with an error code ({@link OidcLoginError}) and keeps no login record.
 * <p>
 * The redirect URI at the IdP is the callback path of the OIDC provider with the scheme, the host and the port of the
 * request, without the default port of the scheme. The request has those parts of the address that the servlet
 * container gives: a proxy changes them only when the Spring property of the forwarded headers permits it.
 * <p>
 * The cloud mode has no OIDC login strategy, so each start is an unknown OIDC provider there. Core then reads no
 * setting, no tenant document and makes no request to an IdP. Each refused start writes 1 line to the log with the
 * reason. The line names the provider ID only after the check of its form, so a request cannot put free text into the
 * log, and it never has the hash, the state, the nonce, the PKCE verifier or a part of an answer of the IdP.
 */
@RestController
@Tag(name = OidcApiDocs.TAG)
final class OidcLoginController {

	private static final String BASE = ApiPath.PREFIX + "/auth/oidc/{providerId}";

	static final String PATH = BASE + "/login";

	/** The path of the redirect URI of an OIDC provider, at which the IdP answers. */
	static final String CALLBACK_PATH = BASE + "/callback";

	static final String LOGIN_VERIFIER_HASH = "login-verifier-hash";

	/** SHA-256 in the base64url form without padding: 32 bytes are 43 characters. */
	private static final Pattern HASH_FORM = Pattern.compile("[A-Za-z0-9_-]{43}");

	private static final Log log = LogFactory.getLog(OidcLoginController.class);

	private final DeploymentMode mode;

	private final SettingReader settings;

	private final OidcDiscoveryCache discovery;

	private final LoginPlaces places;

	private final OidcStartedLogins logins;

	private final Clock clock;

	OidcLoginController(OpenCeliumProperties properties, SettingReader settings, OidcDiscoveryCache discovery,
			@Qualifier(OidcConfig.LOGIN_PLACES) LoginPlaces places, OidcStartedLogins logins, Clock clock) {
		this.mode = properties.deploymentMode();
		this.settings = settings;
		this.discovery = discovery;
		this.places = places;
		this.logins = logins;
		this.clock = clock;
	}

	@GetMapping(PATH)
	@Operation(summary = "Start an OIDC login",
			description = "The browser opens this endpoint. Core redirects the browser to the login page of the IdP of"
					+ " the OIDC provider. An error redirects the browser to the login page of the frontend, "
					+ OidcLoginError.FRONTEND_PATH + ", with the error code after the #, for example #error=idp-error."
					+ " The redirect has no body.")
	@ApiResponse(responseCode = "302", description = "The header Location is the login page of the IdP. After an"
			+ " error it is the login page of the frontend with 1 of these error codes. unknown-provider: no OIDC"
			+ " provider has the provider ID, or the deployment mode is the cloud mode. bad-request: the hash of the"
			+ " login verifier is missing or not valid. idp-error: the IdP gives no discovery document. After a failed"
			+ " read of the document, core gives this error at once for 10 seconds. idp-busy: core lets a limited number"
			+ " of OIDC logins wait for an IdP at the same time. This login got no place in 5 seconds, or too many"
			+ " logins wait for a place already. The person can start the login again later.")
	ResponseEntity<Void> login(
			@Parameter(description = "The provider ID of the OIDC provider.") @PathVariable("providerId")
			String providerId,
			@Parameter(description = "The SHA-256 hash of the login verifier of the HTTP client, in the base64url"
					+ " form without padding: 43 characters. The exchange of the login code gives the login verifier"
					+ " itself.") @RequestParam(name = LOGIN_VERIFIER_HASH, required = false) String loginVerifierHash,
			HttpServletRequest request) {
		return switch (mode) {
			case SELF_HOST -> start(providerId, loginVerifierHash, request);
			case CLOUD -> refuse(OidcLoginError.UNKNOWN_PROVIDER, "the cloud mode has no OIDC login strategy.");
		};
	}

	/**
	 * Checks the form of the provider ID and of the hash before any read of a setting, finds the OIDC provider, reads
	 * its discovery document, keeps the login record and redirects the browser to the IdP. The login record is the
	 * last step before the redirect, so a refused start keeps none.
	 */
	private ResponseEntity<Void> start(String providerId, String loginVerifierHash, HttpServletRequest request) {
		if (!OidcProviders.isProviderId(providerId)) {
			return refuse(OidcLoginError.UNKNOWN_PROVIDER, "the provider ID has no valid form.");
		}
		if (loginVerifierHash == null || !HASH_FORM.matcher(loginVerifierHash).matches()) {
			return refuse(OidcLoginError.BAD_REQUEST,
					"the hash of the login verifier is missing or not valid for the OIDC provider " + providerId + ".");
		}
		Optional<OidcProvider> provider = OidcProvider.find(settings.items(OidcProviders.KEY), providerId);
		if (provider.isEmpty()) {
			return refuse(OidcLoginError.UNKNOWN_PROVIDER,
					"no OIDC provider has the provider ID " + providerId + ".");
		}
		OidcDiscoveryDocument document;
		try {
			document = documentOf(providerId, provider.get().issuerUrl());
		}
		catch (LoginPlacesBusyException ex) {
			return refuse(OidcLoginError.IDP_BUSY,
					"other logins still wait for an IdP, so the login of the OIDC provider " + providerId
							+ " got no place.");
		}
		catch (NoDiscoveryDocumentException ex) {
			return refuse(OidcLoginError.IDP_ERROR, ex.getMessage());
		}
		OidcAuthorizationRequest authorization = OidcAuthorizationRequest.create(document, provider.get().clientId(),
				redirectUri(request, providerId));
		logins.keep(new OidcLoginRecord(null, TenantId.SELF_HOST.value(), providerId, authorization.state(),
				authorization.nonce(), authorization.codeVerifier(), loginVerifierHash,
				clock.instant().plus(OidcLoginRecord.LIFE)));
		return ResponseEntity.status(HttpStatus.FOUND).location(authorization.uri()).build();
	}

	/** The discovery document of the issuer URL. The start needs a place only when core must ask the IdP for it. */
	private OidcDiscoveryDocument documentOf(String providerId, String issuerUrl) {
		return discovery.kept(providerId, issuerUrl)
			.orElseGet(() -> places.inAPlace(() -> discovery.discover(providerId, issuerUrl)));
	}

	/**
	 * The scheme, the host and the port of the request, without the default port, then the callback path. The answer of
	 * the IdP uses the same method, so the token request has the redirect URI of the authorization request.
	 */
	static String redirectUri(HttpServletRequest request, String providerId) {
		return ServletUriComponentsBuilder.fromContextPath(request)
			.path(CALLBACK_PATH)
			.buildAndExpand(providerId)
			.toUriString();
	}

	/**
	 * The redirect of the browser to the frontend with the error code, and the line of the log. The reason is a fixed
	 * text. It names the provider ID only when the caller checked the form of the ID, and it holds no other value of
	 * the request.
	 */
	private static ResponseEntity<Void> refuse(OidcLoginError error, String reason) {
		log.info("The start of an OIDC login is refused with the code " + error.code() + ": " + reason);
		return ResponseEntity.status(HttpStatus.FOUND).location(error.target()).build();
	}

}
