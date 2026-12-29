package io.opencelium.core.auth.login;

import java.util.List;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.core.config.DeploymentMode;

final class LoginStrategies {

	private static final AuthenticationManager NO_LOGIN_STRATEGY = attempt -> {
		throw new ProviderNotFoundException("No login strategy of this deployment mode accepts a password.");
	};

	private final DeploymentMode mode;

	private final UserDetailsService userLookup;

	private final PasswordEncoder passwordEncoder;

	private final AuthenticationProvider ldapLoginStrategy;

	LoginStrategies(DeploymentMode mode, UserDetailsService userLookup, PasswordEncoder passwordEncoder,
			AuthenticationProvider ldapLoginStrategy) {
		this.mode = mode;
		this.userLookup = userLookup;
		this.passwordEncoder = passwordEncoder;
		this.ldapLoginStrategy = ldapLoginStrategy;
	}

	List<AuthenticationProvider> providers() {
		return switch (mode) {
			case SELF_HOST -> List.of(new LoginStrategySelection(userLookup, passwordEncoder, ldapLoginStrategy));
			// In the cloud mode, only the Service Portal authenticates a person.
			case CLOUD -> List.of();
		};
	}

	AuthenticationManager authenticationManager() {
		List<AuthenticationProvider> providers = providers();
		return providers.isEmpty() ? NO_LOGIN_STRATEGY : new ProviderManager(providers);
	}

}
