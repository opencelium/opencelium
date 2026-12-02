package io.opencelium.core.auth.login;

import java.util.List;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.core.config.DeploymentMode;

/**
 * The login strategies of the deployment mode, as authentication providers of Spring Security. The self-host mode has
 * the local login strategy, the password of an OpenCelium user in the database of core, and the LDAP login strategy.
 * The selection of the login strategy gives each login to 1 of them ({@link LoginStrategySelection}). The cloud mode
 * has none, because only the Service Portal authenticates a person there; a login then fails for each name and each
 * password, and no attempt reaches the LDAP login strategy.
 */
final class LoginStrategies {

	/** The authentication of a deployment mode without a login strategy: each attempt fails. */
	private static final AuthenticationManager NO_LOGIN_STRATEGY = attempt -> {
		throw new ProviderNotFoundException("No login strategy of this deployment mode accepts a password.");
	};

	private final DeploymentMode mode;

	private final UserDetailsService userLookup;

	private final PasswordEncoder passwordEncoder;

	private final AuthenticationProvider ldapLoginStrategy;

	/**
	 * @param userLookup        finds the OpenCelium user of the name of a login
	 * @param passwordEncoder   compares the password of a login with the password hash of the user
	 * @param ldapLoginStrategy the LDAP login strategy, for an unknown name and for a user with an LDAP link; the
	 *                          principal of its authenticated result is the {@link io.opencelium.core.user.LdapUser}
	 *                          value of the OpenCelium user
	 */
	LoginStrategies(DeploymentMode mode, UserDetailsService userLookup, PasswordEncoder passwordEncoder,
			AuthenticationProvider ldapLoginStrategy) {
		this.mode = mode;
		this.userLookup = userLookup;
		this.passwordEncoder = passwordEncoder;
		this.ldapLoginStrategy = ldapLoginStrategy;
	}

	/** The providers of the deployment mode; empty in the cloud mode. A switch, so a new mode needs its own rule. */
	List<AuthenticationProvider> providers() {
		return switch (mode) {
			case SELF_HOST -> List.of(new LoginStrategySelection(userLookup, passwordEncoder, ldapLoginStrategy));
			case CLOUD -> List.of();
		};
	}

	/** The providers of the deployment mode in 1 authentication manager, for the login service. */
	AuthenticationManager authenticationManager() {
		List<AuthenticationProvider> providers = providers();
		return providers.isEmpty() ? NO_LOGIN_STRATEGY : new ProviderManager(providers);
	}

}
