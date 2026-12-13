package io.opencelium.core.auth.oidc;

/** The endpoint group of the OIDC login in the API documentation, which its 3 controllers share. */
final class OidcApiDocs {

	static final String TAG = "OIDC login";

	static final String TAG_DESCRIPTION = "The login with an OIDC provider of the installation, only in the self-host"
			+ " mode: the login options, the start of an OIDC login and the answer of the IdP. The browser opens the"
			+ " start and the answer, and core redirects it.";

	private OidcApiDocs() {
	}

}
