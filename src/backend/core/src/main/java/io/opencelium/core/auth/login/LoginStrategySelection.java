package io.opencelium.core.auth.login;

import java.util.List;

import org.springframework.security.authentication.AccountStatusUserDetailsChecker;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.core.auth.ldap.LdapLinkedUser;
import io.opencelium.core.user.LdapUser;

final class LoginStrategySelection implements AuthenticationProvider {

	private static final String FIXED_HASH_TEXT = "ldap-link-timing";

	private final AuthenticationProvider localLoginStrategy;

	private final AuthenticationProvider ldapLoginStrategy;

	private final PasswordEncoder passwordEncoder;

	private volatile String fixedHash;

	LoginStrategySelection(UserDetailsService userLookup, PasswordEncoder passwordEncoder,
			AuthenticationProvider ldapLoginStrategy) {
		this.localLoginStrategy = localLoginStrategy(userLookup, passwordEncoder);
		this.ldapLoginStrategy = ldapLoginStrategy;
		this.passwordEncoder = passwordEncoder;
	}

	@Override
	public Authentication authenticate(Authentication attempt) {
		try {
			return localLoginStrategy.authenticate(attempt);
		}
		catch (UsernameNotFoundException unknownName) {
			return ldapLogin(attempt, null);
		}
		catch (LdapLinkFound linked) {
			compareWithTheFixedHash(attempt);
			return ldapLogin(attempt, linked.user());
		}
		catch (NoPasswordHash noPasswordHash) {
			compareWithTheFixedHash(attempt);
			throw new BadCredentialsException("The password is not correct.");
		}
	}

	@Override
	public boolean supports(Class<?> authentication) {
		return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
	}

	/**
	 * The password provider stops before its compare for a user with an LDAP link and for a user without a password
	 * hash. This one costs as much as the compare for an unknown name: without it, the time of the answer would show
	 * which names belong to such users.
	 */
	private void compareWithTheFixedHash(Authentication attempt) {
		if (attempt.getCredentials() == null) {
			return;
		}
		String hash = fixedHash;
		if (hash == null) {
			hash = passwordEncoder.encode(FIXED_HASH_TEXT);
			fixedHash = hash;
		}
		passwordEncoder.matches(attempt.getCredentials().toString(), hash);
	}

	private Authentication ldapLogin(Authentication attempt, LoginUser linkedUser) {
		var ldapAttempt = UsernamePasswordAuthenticationToken.unauthenticated(attempt.getName(),
				attempt.getCredentials());
		if (linkedUser != null) {
			ldapAttempt.setDetails(new LdapLinkedUser(linkedUser.ldapLinkDirectoryId(), linkedUser.ldapLinkDn(),
					linkedUser.ldapUser()));
		}
		Authentication login = ldapLoginStrategy.authenticate(ldapAttempt);
		if (login == null || !(login.getPrincipal() instanceof LdapUser user)) {
			throw new IllegalStateException("The LDAP login strategy gave no OpenCelium user.");
		}
		// Only after the correct LDAP password: a wrong one must not show that the user is locked.
		if (linkedUser != null && linkedUser.locked()) {
			throw new LockedException("The OpenCelium user is locked.");
		}
		return UsernamePasswordAuthenticationToken.authenticated(LoginUser.of(user), null, List.of());
	}

	private static AuthenticationProvider localLoginStrategy(UserDetailsService userLookup,
			PasswordEncoder passwordEncoder) {
		var provider = new DaoAuthenticationProvider(userLookup);
		provider.setPasswordEncoder(passwordEncoder);
		// The selection must tell an unknown name from a wrong password. For an unknown name, the provider still
		// compares the password with a fixed hash.
		provider.setHideUserNotFoundExceptions(false);
		// The default examines the lock before the password and keeps that error for a wrong password too. So the check
		// after the password below is the only check of the lock: the default there does not examine it.
		provider.setPreAuthenticationChecks(user -> {
			if (user instanceof LoginUser loginUser && loginUser.ldapLinkDn() != null) {
				throw new LdapLinkFound(loginUser);
			}
			if (user.getPassword() == null) {
				throw new NoPasswordHash();
			}
		});
		provider.setPostAuthenticationChecks(new AccountStatusUserDetailsChecker());
		return provider;
	}

	private static final class NoPasswordHash extends AuthenticationException {

		NoPasswordHash() {
			super("The OpenCelium user of the name has no password hash.");
		}

	}

	private static final class LdapLinkFound extends AuthenticationException {

		private final transient LoginUser user;

		LdapLinkFound(LoginUser user) {
			super("The OpenCelium user of the name has an LDAP link.");
			this.user = user;
		}

		LoginUser user() {
			return user;
		}

	}

}
