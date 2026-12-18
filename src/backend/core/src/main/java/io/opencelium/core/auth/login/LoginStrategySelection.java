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

/**
 * Selects the login strategy of 1 login of the self-host mode from the OpenCelium user of the name. The local login
 * strategy reads that user, once for the login, and the selection gives the login to the LDAP login strategy in 2
 * cases:
 * <ul>
 * <li>No OpenCelium user has the name. The local login strategy first compares the password with a fixed hash, so
 * that without an LDAP configuration the time of the answer does not show which names exist.</li>
 * <li>The user has an LDAP link. The check of the user before the password gives it to the LDAP login strategy, with
 * the DN of the link and the user, so that the LDAP login strategy reads the user no second time. First the selection
 * compares the password with a fixed hash of its own, which costs as much as the compare of an unknown name, so that
 * the time of the answer does not show which names belong to LDAP OpenCelium users.</li>
 * </ul>
 * Each other user gets only the local login strategy: a wrong password is refused, and the LDAP login strategy gets no
 * attempt. A user without a password hash in its login, a user that logs in through an OIDC provider, gets the refusal
 * of a wrong password after the compare with the fixed hash of the selection, so that the time of the answer does not
 * show which names belong to such users either. A successful LDAP login gives the OpenCelium user of the LDAP login
 * strategy in the form of the local login: its ID, its tenant and its roles.
 * <p>
 * The local login strategy is the password provider of Spring Security. It examines the lock of the user after the
 * password, so that only the correct password learns that the user is locked. The selection does the same for a user
 * with an LDAP link: it refuses a locked user with {@link LockedException} only after the LDAP login strategy accepted
 * the LDAP password, so that a wrong LDAP password gets the refusal of a wrong password.
 */
final class LoginStrategySelection implements AuthenticationProvider {

	/**
	 * The text of the fixed hash of the paths that the password provider ends before its compare; the selection ignores
	 * the result of the compare with it.
	 */
	private static final String FIXED_HASH_TEXT = "ldap-link-timing";

	private final AuthenticationProvider localLoginStrategy;

	private final AuthenticationProvider ldapLoginStrategy;

	private final PasswordEncoder passwordEncoder;

	/** The fixed hash of the selection, encoded at its first use, as the password provider encodes its own. */
	private volatile String fixedHash;

	/**
	 * @param userLookup        finds the OpenCelium user of the name of a login
	 * @param passwordEncoder   compares the password of a login with the password hash of the user
	 * @param ldapLoginStrategy the LDAP login strategy; the principal of its authenticated result is the
	 *                          {@link LdapUser} of the OpenCelium user
	 */
	LoginStrategySelection(UserDetailsService userLookup, PasswordEncoder passwordEncoder,
			AuthenticationProvider ldapLoginStrategy) {
		this.localLoginStrategy = localLoginStrategy(userLookup, passwordEncoder);
		this.ldapLoginStrategy = ldapLoginStrategy;
		this.passwordEncoder = passwordEncoder;
	}

	/**
	 * A refusal of the local login strategy or of the LDAP login strategy leaves the selection as it is, and so does the
	 * error of a user that the local login strategy cannot read.
	 *
	 * @return the login of the local login strategy, or of the LDAP login strategy with a {@link LoginUser} principal
	 * @throws LockedException         when the user with an LDAP link is locked and the LDAP password is correct
	 * @throws BadCredentialsException when the user has no LDAP link and no password hash in its login
	 * @throws IllegalStateException   when the LDAP login strategy gives no OpenCelium user
	 */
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
	 * Compares the password with the fixed hash, as the password provider does for a name without a user: the password
	 * provider stops before its compare for a user with an LDAP link and for a user without a password hash.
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

	/**
	 * @param linkedUser the user with an LDAP link of the name, or {@code null} when no OpenCelium user has the name
	 */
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
		if (linkedUser != null && linkedUser.locked()) {
			throw new LockedException("The OpenCelium user is locked.");
		}
		return UsernamePasswordAuthenticationToken.authenticated(LoginUser.of(user), null, List.of());
	}

	/**
	 * The password provider of Spring Security. It shows a name without a user, after the compare with the fixed hash,
	 * so that the selection can tell it from a wrong password. Its check before the password gives a user with an LDAP
	 * link to the selection: such a user has no password in core.
	 */
	private static AuthenticationProvider localLoginStrategy(UserDetailsService userLookup,
			PasswordEncoder passwordEncoder) {
		var provider = new DaoAuthenticationProvider(userLookup);
		provider.setPasswordEncoder(passwordEncoder);
		provider.setHideUserNotFoundExceptions(false);
		// The default examines the account before the password and keeps that error for a wrong password too.
		provider.setPreAuthenticationChecks(user -> {
			if (user instanceof LoginUser loginUser && loginUser.ldapLinkDn() != null) {
				throw new LdapLinkFound(loginUser);
			}
			// A compare with no hash ends at once: the selection compares with its fixed hash instead.
			if (user.getPassword() == null) {
				throw new NoPasswordHash();
			}
		});
		provider.setPostAuthenticationChecks(new AccountStatusUserDetailsChecker());
		return provider;
	}

	/**
	 * The user of the name has no LDAP link and no password hash in its login, so no password logs it in. The selection
	 * catches it, so it never leaves the login strategies.
	 */
	private static final class NoPasswordHash extends AuthenticationException {

		NoPasswordHash() {
			super("The OpenCelium user of the name has no password hash.");
		}

	}

	/**
	 * The user of the name has an LDAP link, so only the LDAP login strategy logs it in. The selection catches it, so it
	 * never leaves the login strategies.
	 */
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
