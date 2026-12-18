package io.opencelium.core.auth.login;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.user.LdapUser;
import io.opencelium.core.user.UserAccount;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The self-host mode logs in an OpenCelium user with the password; the cloud mode has no login strategy here.
 * <p>
 * With the LDAP login strategy, the selection reads the OpenCelium user of the name. A user without an LDAP link gets
 * only the local login strategy, also when the password is wrong or when the user has no password, as a user of an
 * OIDC login: the LDAP login strategy gets no attempt. An unknown name and a user with an LDAP link get the LDAP login
 * strategy, and its result is the result of the login. A successful LDAP login gives the OpenCelium user of the LDAP
 * login strategy, in the form of the local login: its ID, its tenant and its roles. In the cloud mode no attempt
 * reaches the LDAP login strategy, and each attempt fails. The LDAP login strategy of the cases is a fake that records
 * each attempt.
 */
class LoginStrategiesTest {

	private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	private static final String PASSWORD = "Alice-Password-1";

	private final String passwordHash = PASSWORD_ENCODER.encode(PASSWORD);

	private final UserDetailsService userLookup = name -> {
		if (!name.equals("alice")) {
			throw new UsernameNotFoundException("No such user.");
		}
		return User.withUsername("alice").password(passwordHash).build();
	};

	/** The password of the LDAP account of the cases, which only the fake LDAP login strategy knows. */
	private final String ldapPassword = UUID.randomUUID().toString();

	/** The password of the local OpenCelium user {@code carol} of the cases. */
	private final String localPassword = UUID.randomUUID().toString();

	private final UserAccount carol = new UserAccount("carol-id", TenantId.SELF_HOST, "carol", "carol@example.com",
			PASSWORD_ENCODER.encode(localPassword), Set.of(), false, true, null, null);

	/** An LDAP OpenCelium user to which an admin gave a role. */
	private final UserAccount jdoe = new UserAccount("jdoe-id", TenantId.SELF_HOST, "jdoe", "jdoe@example.com", null,
			Set.of(Roles.ADMIN), false, false, new UserAccount.LdapLink("corp", "cn=jdoe,ou=people,dc=example,dc=com"),
			null);

	/** An OpenCelium user with an OIDC link: it has no password, and it is not a local OpenCelium user. */
	private final UserAccount oidcUser = new UserAccount("oidc-id", TenantId.SELF_HOST, "kc-5d4c3b2a", null, null,
			Set.of(), false, false, null, null);

	/**
	 * An OpenCelium user with an OIDC link that kept the password hash of the time before the link, as the email link of
	 * an OIDC login leaves it. It is not a local OpenCelium user, and its password is {@link #localPassword}.
	 */
	private final UserAccount dora = new UserAccount("dora-id", TenantId.SELF_HOST, "dora", "dora@example.com",
			PASSWORD_ENCODER.encode(localPassword), Set.of(), false, false, null, null);

	/** The OpenCelium user of {@link #jdoe}, as the LDAP login strategy gives it after a correct LDAP password. */
	private final LdapUser jdoeOfTheLdapLogin = new LdapUser("jdoe-id", TenantId.SELF_HOST, "jdoe",
			Set.of(Roles.ADMIN));

	/** The OpenCelium user that the LDAP login strategy makes for the LDAP account of an unknown name. */
	private final LdapUser newLdapUser = new LdapUser("rroe-id", TenantId.SELF_HOST, "rroe", Set.of());

	/** The stored OpenCelium users of the cases, by username. */
	private final UserDetailsService users = name -> {
		Map<String, UserAccount> stored = Map.of("carol", carol, "jdoe", jdoe, "kc-5d4c3b2a", oidcUser, "dora",
				dora);
		UserAccount user = stored.get(name);
		if (user == null) {
			throw new UsernameNotFoundException("No such user.");
		}
		return LoginUser.of(user);
	};

	private final RecordingLdapLoginStrategy ldap = new RecordingLdapLoginStrategy();

	@Test
	void providersHaveTheLocalLoginStrategyWhenTheModeIsSelfHost() {
		List<AuthenticationProvider> providers = new LoginStrategies(DeploymentMode.SELF_HOST, userLookup,
				PASSWORD_ENCODER, ldap).providers();

		Authentication login = new ProviderManager(providers)
				.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("alice", PASSWORD));

		assertThat(login.isAuthenticated()).isTrue();
		assertThat(login.getName()).isEqualTo("alice");
	}

	@Test
	void providersAreEmptyWhenTheModeIsCloud() {
		assertThat(new LoginStrategies(DeploymentMode.CLOUD, userLookup, PASSWORD_ENCODER, ldap).providers()).isEmpty();
	}

	@Test
	void authenticateGivesTheOpenCeliumUserOfTheLdapLoginStrategyWhenTheNameIsUnknown() {
		ldap.acceptAs(newLdapUser);
		AuthenticationManager strategies = loginStrategies(DeploymentMode.SELF_HOST);

		Authentication login = strategies.authenticate(attempt("rroe", ldapPassword));

		assertThat(login.isAuthenticated()).isTrue();
		assertLoginUserOf(login, newLdapUser);
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy")
			.containsExactly(new Attempt("rroe", ldapPassword));
	}

	@Test
	void authenticateGivesTheOpenCeliumUserOfTheLdapLinkWhenTheUserHasAnLdapLink() {
		ldap.acceptAs(jdoeOfTheLdapLogin);
		AuthenticationManager strategies = loginStrategies(DeploymentMode.SELF_HOST);

		Authentication login = strategies.authenticate(attempt("jdoe", ldapPassword));

		assertThat(login.isAuthenticated()).isTrue();
		assertLoginUserOf(login, jdoeOfTheLdapLogin);
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy")
			.containsExactly(new Attempt("jdoe", ldapPassword));
	}

	@Test
	void authenticateThrowsBadCredentialsWhenTheLdapLoginStrategyRefusesThePasswordOfAnLdapUser() {
		ldap.refuse();
		AuthenticationManager strategies = loginStrategies(DeploymentMode.SELF_HOST);
		String wrongPassword = UUID.randomUUID().toString();

		assertThatExceptionOfType(BadCredentialsException.class)
			.isThrownBy(() -> strategies.authenticate(attempt("jdoe", wrongPassword)));
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy")
			.containsExactly(new Attempt("jdoe", wrongPassword));
	}

	@Test
	void authenticateThrowsBadCredentialsWhenTheLdapLoginStrategyRefusesAnUnknownName() {
		ldap.refuse();
		AuthenticationManager strategies = loginStrategies(DeploymentMode.SELF_HOST);

		assertThatExceptionOfType(BadCredentialsException.class)
			.isThrownBy(() -> strategies.authenticate(attempt("nobody", ldapPassword)));
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy")
			.containsExactly(new Attempt("nobody", ldapPassword));
	}

	@Test
	void authenticateUsesOnlyTheLocalLoginStrategyWhenTheUserHasNoLdapLinkAndThePasswordIsCorrect() {
		ldap.acceptAs(newLdapUser);
		AuthenticationManager strategies = loginStrategies(DeploymentMode.SELF_HOST);

		Authentication login = strategies.authenticate(attempt("carol", localPassword));

		assertThat(login.isAuthenticated()).isTrue();
		assertThat(login.getPrincipal()).isEqualTo(LoginUser.of(carol));
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy").isEmpty();
	}

	@Test
	void authenticateThrowsBadCredentialsWithoutAnLdapAttemptWhenTheUserHasNoLdapLinkAndThePasswordIsWrong() {
		ldap.acceptAs(newLdapUser);
		AuthenticationManager strategies = loginStrategies(DeploymentMode.SELF_HOST);

		assertThatExceptionOfType(BadCredentialsException.class)
			.isThrownBy(() -> strategies.authenticate(attempt("carol", ldapPassword)));
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy").isEmpty();
	}

	@Test
	void authenticateThrowsBadCredentialsWithoutAnLdapAttemptWhenTheUserHasNoLdapLinkAndNoPassword() {
		ldap.acceptAs(newLdapUser);
		AuthenticationManager strategies = loginStrategies(DeploymentMode.SELF_HOST);

		assertThatExceptionOfType(BadCredentialsException.class)
			.isThrownBy(() -> strategies.authenticate(attempt("kc-5d4c3b2a", ldapPassword)));
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy").isEmpty();
	}

	@Test
	void authenticateThrowsBadCredentialsWithoutAnLdapAttemptWhenTheUserHasAnOidcLinkAndThePasswordIsCorrect() {
		ldap.acceptAs(newLdapUser);
		AuthenticationManager strategies = loginStrategies(DeploymentMode.SELF_HOST);

		assertThatExceptionOfType(BadCredentialsException.class)
			.isThrownBy(() -> strategies.authenticate(attempt("dora", localPassword)));
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy").isEmpty();
	}

	@Test
	void authenticateThrowsProviderNotFoundWithoutAnLdapAttemptWhenTheModeIsCloud() {
		ldap.acceptAs(newLdapUser);
		AuthenticationManager strategies = loginStrategies(DeploymentMode.CLOUD);

		assertThatExceptionOfType(ProviderNotFoundException.class)
			.isThrownBy(() -> strategies.authenticate(attempt("rroe", ldapPassword)));
		assertThatExceptionOfType(ProviderNotFoundException.class)
			.isThrownBy(() -> strategies.authenticate(attempt("jdoe", ldapPassword)));
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy").isEmpty();
	}

	@Test
	void authenticateComparesThePasswordWithAHashForAUserWithAnLdapLinkAsForAnUnknownName() {
		CountingPasswordEncoder passwordEncoder = new CountingPasswordEncoder();
		AuthenticationManager strategies = new LoginStrategies(DeploymentMode.SELF_HOST, users, passwordEncoder, ldap)
			.authenticationManager();
		ldap.acceptAs(newLdapUser);
		strategies.authenticate(attempt("rroe", ldapPassword));
		int unknownName = passwordEncoder.hashCompares();
		passwordEncoder.reset();
		ldap.acceptAs(jdoeOfTheLdapLogin);

		strategies.authenticate(attempt("jdoe", ldapPassword));

		assertThat(unknownName).as("the compares with a hash of a login with an unknown name").isPositive();
		assertThat(passwordEncoder.hashCompares()).as("the compares with a hash of a login of a user with an LDAP link")
			.isEqualTo(unknownName);
	}

	@ParameterizedTest
	@ValueSource(strings = { "kc-5d4c3b2a", "dora" })
	void authenticateComparesThePasswordWithAHashForAUserWithAnOidcLinkAsForAWrongPasswordOfALocalUser(String username) {
		CountingPasswordEncoder passwordEncoder = new CountingPasswordEncoder();
		AuthenticationManager strategies = new LoginStrategies(DeploymentMode.SELF_HOST, users, passwordEncoder, ldap)
			.authenticationManager();
		assertThatExceptionOfType(BadCredentialsException.class)
			.isThrownBy(() -> strategies.authenticate(attempt("carol", "Wrong-" + localPassword)));
		int wrongPassword = passwordEncoder.hashCompares();
		passwordEncoder.reset();

		assertThatExceptionOfType(BadCredentialsException.class)
			.isThrownBy(() -> strategies.authenticate(attempt(username, localPassword)));

		assertThat(wrongPassword).as("the compares with a hash of a wrong password of a local user").isPositive();
		assertThat(passwordEncoder.hashCompares()).as("the compares with a hash of a login of a user with an OIDC link")
			.isEqualTo(wrongPassword);
		assertThat(ldap.attempts()).as("the attempts of the LDAP login strategy").isEmpty();
	}

	/** The login strategies of the mode with the stored users of the cases and the fake LDAP login strategy. */
	private AuthenticationManager loginStrategies(DeploymentMode mode) {
		return new LoginStrategies(mode, users, PASSWORD_ENCODER, ldap).authenticationManager();
	}

	/** The principal of the login is the user of the login service, with the ID, the tenant and the roles. */
	private static void assertLoginUserOf(Authentication login, LdapUser user) {
		assertThat(login.getPrincipal()).as("the principal of the login").isInstanceOf(LoginUser.class);
		LoginUser loginUser = (LoginUser) login.getPrincipal();
		assertThat(loginUser.userId()).isEqualTo(user.id());
		assertThat(loginUser.tenantId()).isEqualTo(user.tenantId());
		assertThat(loginUser.roles()).isEqualTo(user.roles());
	}

	/** A login with the name and the password, as the login service gives it to the login strategies. */
	private static Authentication attempt(String name, String password) {
		return UsernamePasswordAuthenticationToken.unauthenticated(name, password);
	}

	/**
	 * 1 attempt at the LDAP login strategy.
	 *
	 * @param name     the name of the attempt
	 * @param password the password of the attempt
	 */
	private record Attempt(String name, Object password) {

	}

	/**
	 * The password encoder of the cases, which counts each compare of a password with a hash. A compare with no hash,
	 * for example with the missing password hash of a user without a password, ends at once and takes no time of a
	 * hash, so it does not count.
	 */
	private static final class CountingPasswordEncoder implements PasswordEncoder {

		private int hashCompares;

		int hashCompares() {
			return hashCompares;
		}

		void reset() {
			hashCompares = 0;
		}

		@Override
		public String encode(CharSequence rawPassword) {
			return PASSWORD_ENCODER.encode(rawPassword);
		}

		@Override
		public boolean matches(CharSequence rawPassword, String encodedPassword) {
			if (encodedPassword != null && !encodedPassword.isBlank()) {
				hashCompares++;
			}
			return PASSWORD_ENCODER.matches(rawPassword, encodedPassword);
		}

		@Override
		public boolean upgradeEncoding(String encodedPassword) {
			return PASSWORD_ENCODER.upgradeEncoding(encodedPassword);
		}

	}

	/**
	 * An LDAP login strategy that records the name and the password of each attempt, and accepts each attempt as the
	 * OpenCelium user of the case or refuses each one. The principal of an accepted attempt is the user value of the
	 * LDAP login.
	 */
	private static final class RecordingLdapLoginStrategy implements AuthenticationProvider {

		private final List<Attempt> attempts = new ArrayList<>();

		/** The OpenCelium user of an accepted attempt, or {@code null} when the strategy refuses each attempt. */
		private LdapUser user;

		void acceptAs(LdapUser acceptedUser) {
			this.user = acceptedUser;
		}

		void refuse() {
			this.user = null;
		}

		List<Attempt> attempts() {
			return List.copyOf(attempts);
		}

		@Override
		public Authentication authenticate(Authentication attempt) {
			attempts.add(new Attempt(attempt.getName(), attempt.getCredentials()));
			if (user == null) {
				throw new BadCredentialsException("The LDAP directory refused the password.");
			}
			return UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
		}

		@Override
		public boolean supports(Class<?> authentication) {
			return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
		}

	}

}
