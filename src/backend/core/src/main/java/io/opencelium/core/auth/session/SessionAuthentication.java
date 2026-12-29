package io.opencelium.core.auth.session;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.stereotype.Component;

import io.opencelium.core.secrets.keys.TokenSignature;

@Component
final class SessionAuthentication {

	private final TokenSignature signature;

	SessionAuthentication(TokenSignature signature) {
		this.signature = signature;
	}

	AuthenticationProvider sessionJwts() {
		var provider = new JwtAuthenticationProvider(
				signature.decoder(SessionTokens.SESSION_JWT_TYPE, SessionTokens.ISSUER));
		provider.setJwtAuthenticationConverter(SessionTokens::authenticationOf);
		return provider;
	}

	AuthenticationProvider refreshTokens() {
		var provider = new JwtAuthenticationProvider(
				signature.decoder(SessionTokens.REFRESH_TOKEN_TYPE, SessionTokens.ISSUER));
		provider.setJwtAuthenticationConverter(SessionTokens::authenticationOfRefreshToken);
		return provider;
	}

	AuthenticationProvider loginCodes() {
		var provider = new JwtAuthenticationProvider(
				signature.decoder(LoginCodes.LOGIN_CODE_TYPE, SessionTokens.ISSUER));
		provider.setJwtAuthenticationConverter(SessionTokens::authenticationOfLoginCode);
		return provider;
	}

}
