package io.opencelium.core.auth.session;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.stereotype.Component;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.secrets.keys.TokenSignature;

/**
 * The authentication of the 3 token types of core, for the security filter chains. Each provider accepts only a token
 * of its own type and issuer, with a valid signature and before its expiry, and gives the login of the request with a
 * {@link UserPrincipal}. The type, the issuer and the claims of a token stay inside this package. Each call gives a
 * new provider, and a caller cannot change its converter.
 */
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
