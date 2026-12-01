package io.opencelium.core.auth.login;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.user.UserService;

/** The login strategies of the deployment mode of core. */
@Configuration(proxyBeanMethods = false)
class LoginConfig {

	@Bean
	LoginStrategies loginStrategies(OpenCeliumProperties properties, UserService users,
			PasswordEncoder passwordEncoder) {
		return new LoginStrategies(properties.deploymentMode(), new LoginLookup(users), passwordEncoder);
	}

}
