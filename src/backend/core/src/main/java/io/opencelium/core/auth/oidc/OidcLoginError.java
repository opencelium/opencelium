package io.opencelium.core.auth.oidc;

import java.net.URI;

/**
 * The errors of an OIDC login, at its start and at the answer of the IdP. The browser opened the endpoint, and the
 * frontend cannot read a response that core gives to the browser, so core redirects the browser to the login page of
 * the frontend with the error code after the {@code #}: the browser sends that part to no server. The target is a path
 * of the origin of core without a host, and nothing of the request changes it. The redirect has no body, and the target
 * holds no message text and no value of the request.
 */
enum OidcLoginError {

	/** No OIDC provider has the provider ID, or the deployment mode has no OIDC login strategy. */
	UNKNOWN_PROVIDER("unknown-provider"),

	/** The request has no hash of the login verifier, or the hash is not valid. */
	BAD_REQUEST("bad-request"),

	/** The IdP gives no discovery document. */
	IDP_ERROR("idp-error"),

	/** Other OIDC logins still wait for an IdP, and the request got no place: the same login can succeed later. */
	IDP_BUSY("idp-busy"),

	/**
	 * The answer of the IdP names no login record of the OIDC provider: a wrong state, a second or a late answer, or an
	 * old login whose record core removed because too many newer logins started.
	 */
	LOGIN_EXPIRED("login-expired"),

	/** The ID token has a wrong issuer, audience, signature or nonce, or it expired. */
	INVALID_ID_TOKEN("invalid-id-token"),

	/** The OIDC link or the email of the ID token gives an OpenCelium user that is locked. */
	USER_LOCKED("user-locked"),

	/** Core must make an OpenCelium user with the verified email of the ID token, and another one has that email. */
	EMAIL_TAKEN("email-taken");

	/** The login page of the frontend for an OIDC login. */
	static final String FRONTEND_PATH = "/login/oidc";

	private final String code;

	private final URI target;

	OidcLoginError(String code) {
		this.code = code;
		this.target = URI.create(FRONTEND_PATH + "#error=" + code);
	}

	String code() {
		return code;
	}

	/** The target of the redirect to the frontend. */
	URI target() {
		return target;
	}

}
