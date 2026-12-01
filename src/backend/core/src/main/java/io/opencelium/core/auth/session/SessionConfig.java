package io.opencelium.core.auth.session;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.secrets.keys.TokenSignature;

/**
 * The 2 beans that issue the 3 token types of core: the session JWT and the refresh token of a session, and the login
 * code of a redirect login. Each bean signs with the encoder of its own token type.
 */
@Configuration(proxyBeanMethods = false)
class SessionConfig {

	@Bean
	SessionTokens sessionTokens(TokenSignature signature, Clock clock) {
		return new SessionTokens(signature.encoder(SessionTokens.SESSION_JWT_TYPE),
				signature.encoder(SessionTokens.REFRESH_TOKEN_TYPE), clock);
	}

	@Bean
	LoginCodes loginCodes(TokenSignature signature, Clock clock) {
		return new LoginCodes(signature.encoder(LoginCodes.LOGIN_CODE_TYPE), clock);
	}

}
