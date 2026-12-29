package io.opencelium.core.auth.oidc;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;

record OidcAuthorizationRequest(URI uri, String state, String nonce, String codeVerifier) {

	/** 32 bytes are 43 characters in base64url, the shortest PKCE verifier that RFC 7636 permits. */
	private static final int RANDOM_BYTES = 32;

	private static final int RANDOM_VALUE_LENGTH = (RANDOM_BYTES * 8 + 5) / 6;

	private static final Pattern RANDOM_VALUE_FORM = Pattern.compile("[A-Za-z0-9_-]{" + RANDOM_VALUE_LENGTH + "}");

	private static final SecureRandom RANDOM = new SecureRandom();

	static OidcAuthorizationRequest create(OidcDiscoveryDocument document, String clientId,
			String redirectUri) {
		String state = randomValue();
		String nonce = randomValue();
		String codeVerifier = randomValue();
		OAuth2AuthorizationRequest request = OAuth2AuthorizationRequest.authorizationCode()
			.authorizationUri(document.authorizationEndpoint().toString())
			.clientId(clientId)
			.redirectUri(redirectUri)
			.scope(OidcScopes.OPENID)
			.state(state)
			.additionalParameters(parameters -> {
				parameters.put(OidcParameterNames.NONCE, nonce);
				parameters.put(PkceParameterNames.CODE_CHALLENGE, codeChallengeOf(codeVerifier));
				parameters.put(PkceParameterNames.CODE_CHALLENGE_METHOD, "S256");
			})
			.build();
		return new OidcAuthorizationRequest(URI.create(request.getAuthorizationRequestUri()), state, nonce,
				codeVerifier);
	}

	static boolean hasStateForm(String state) {
		return state != null && RANDOM_VALUE_FORM.matcher(state).matches();
	}

	private static String randomValue() {
		byte[] bytes = new byte[RANDOM_BYTES];
		RANDOM.nextBytes(bytes);
		return base64Url(bytes);
	}

	private static String codeChallengeOf(String codeVerifier) {
		try {
			MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
			return base64Url(sha256.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("Each JVM has SHA-256.", ex);
		}
	}

	private static String base64Url(byte[] bytes) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

}
