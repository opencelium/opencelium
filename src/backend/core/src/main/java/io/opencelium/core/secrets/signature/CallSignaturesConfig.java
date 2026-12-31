package io.opencelium.core.secrets.signature;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.secret.SecretProvider;

@Configuration(proxyBeanMethods = false)
class CallSignaturesConfig {

	@Bean
	CallSignatures callSignatures(SecretProvider secrets) {
		return new CallSignatures(secrets);
	}

}
