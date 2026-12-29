package io.opencelium.core.auth.session;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.core.secrets.keys.TokenSignature;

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
