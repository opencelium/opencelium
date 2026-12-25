package io.opencelium.core.secrets.run;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.core.secrets.keys.SealKeys;

/** The seal of the job messages, with the keys and the secret storage of this installation. */
@Configuration(proxyBeanMethods = false)
class JobMessageSealConfig {

	@Bean
	JobMessageSeal jobMessageSeal(SealKeys keys, SecretProvider secrets) {
		return new JobMessageSeal(keys::engineKey, keys::coreKey, secrets, JobMessageSeal.MAX_DATA_BYTES);
	}

}
