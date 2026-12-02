package io.opencelium.core.auth.login;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.auth.ldap.LdapLoginStrategy;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.user.UserService;

/** The login strategies of the deployment mode of core, and the open endpoint of the login. */
@Configuration(proxyBeanMethods = false)
class LoginConfig {

	@Bean
	LoginStrategies loginStrategies(OpenCeliumProperties properties, UserService users,
			PasswordEncoder passwordEncoder, LdapLoginStrategy ldapLoginStrategy) {
		return new LoginStrategies(properties.deploymentMode(), new LoginLookup(users), passwordEncoder,
				ldapLoginStrategy.authenticationProvider());
	}

	/** The login needs no session JWT: the person has no session yet. */
	@Bean
	OpenEndpoint loginEndpoint() {
		return new OpenEndpoint(HttpMethod.POST, LoginController.PATH);
	}

}
