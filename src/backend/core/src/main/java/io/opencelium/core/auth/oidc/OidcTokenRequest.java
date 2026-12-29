package io.opencelium.core.auth.oidc;

record OidcTokenRequest(String providerId, OidcDiscoveryDocument document, String clientId,
		String redirectUri, String codeVerifier, String nonce) {

	@Override
	public String toString() {
		return "OidcTokenRequest[providerId=" + providerId + ", clientId=" + clientId + ", redirectUri=" + redirectUri
				+ ", codeVerifier=****, nonce=****]";
	}

}
