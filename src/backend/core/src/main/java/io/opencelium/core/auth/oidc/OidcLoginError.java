package io.opencelium.core.auth.oidc;

import java.net.URI;

enum OidcLoginError {

	UNKNOWN_PROVIDER("unknown-provider"),

	BAD_REQUEST("bad-request"),

	IDP_ERROR("idp-error"),

	IDP_BUSY("idp-busy"),

	LOGIN_EXPIRED("login-expired"),

	INVALID_ID_TOKEN("invalid-id-token"),

	USER_LOCKED("user-locked"),

	EMAIL_TAKEN("email-taken");

	/**
	 * A path without a host. No value of a request may be a part of the target, so that core cannot redirect to another
	 * site.
	 */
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

	URI target() {
		return target;
	}

}
