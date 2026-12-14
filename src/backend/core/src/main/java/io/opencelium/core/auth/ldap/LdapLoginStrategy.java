package io.opencelium.core.auth.ldap;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.EmailTakenException;
import io.opencelium.core.user.LdapIdentity;
import io.opencelium.core.user.LdapUser;
import io.opencelium.core.user.LdapUserService;
import io.opencelium.core.user.UserLockedException;
import io.opencelium.core.user.UsernameTakenException;

/**
 * The LDAP login strategy: it logs in a person with the username and the LDAP password of an LDAP account, and gives
 * the {@link LdapUser} of the LDAP account. It reads the LDAP configuration at each login, so that a change applies at
 * the next login on each core instance. The selection of the login strategies uses it through
 * {@link #authenticationProvider()}.
 * <ul>
 * <li>For a name without an OpenCelium user, it searches the LDAP account of the name with the bind DN, binds with the
 * DN of that LDAP account and the LDAP password, and then finds or makes the LDAP OpenCelium user of the LDAP
 * account.</li>
 * <li>For an OpenCelium user with an LDAP link, an {@link LdapLinkedUser} in the details of the attempt, it binds only
 * with the DN of the link and searches nothing. Thus an LDAP account with another DN never logs in as that user.</li>
 * </ul>
 * A wrong LDAP password, 0 or more than 1 LDAP account for the name, no LDAP configuration and an empty password get
 * the refusal of a wrong name or password. Without an LDAP configuration or with an empty password, no request goes to
 * the LDAP directory. An LDAP configuration that does not fit the LDAP directory gets the same refusal, so that the
 * response does not show which names exist: an LDAP server that refuses the bind DN or answers the search with an
 * error, a user search base that is not a DN, and a user search filter that is not a filter. That refusal writes
 * {@link LdapDirectories#CONFIGURATION_WARNING} to the application log for the admin, and a wrong LDAP password never
 * writes it. No LDAP server that answers gets {@link LdapUnavailableException}.
 * <p>
 * The login with a name refuses, after the correct LDAP password, the OpenCelium user of the LDAP link that is locked
 * with {@link LockedException}, as the local login refuses a locked user. It refuses to make a new OpenCelium user with
 * the username or the email of another OpenCelium user with {@link LdapUsernameTakenException} or
 * {@link LdapEmailTakenException}. For an OpenCelium user with an LDAP link in the details of the attempt, the selection
 * of the login strategies examines the lock, because it read that user.
 * <p>
 * 1 login waits for the LDAP servers at most a total wait, for the search and the bind together: the bind gets only
 * the rest of the total wait after the search. When the total wait ends before an LDAP answer, the login gets
 * {@link LdapUnavailableException}. The login endpoint needs no session, so the total wait limits how long 1 request of
 * any person holds a thread of core, whatever the number of server URLs and their timeout.
 * <p>
 * The bind password and the LDAP password exist as bytes only for the requests, and the strategy zeroes them after
 * use, also after an error. No refusal and no log line holds a value of the login or of the LDAP configuration.
 */
public final class LdapLoginStrategy {

	private static final Log log = LogFactory.getLog(LdapLoginStrategy.class);

	/**
	 * The total wait of 1 LDAP login for the LDAP servers. It is a value of the code and not a setting: the login
	 * endpoint is open, and the total wait is the limit of the time that 1 request of any person holds a thread of
	 * core, so no change of a setting may make it longer.
	 */
	private static final Duration TOTAL_WAIT = Duration.ofSeconds(30);

	private final SettingReader settings;

	private final SecretProvider secrets;

	private final LdapClient client;

	private final LdapUserService users;

	private final Duration totalWait;

	/**
	 * A strategy with the total wait of the code for each login.
	 *
	 * @param settings reads the LDAP configuration at each login
	 * @param secrets  reads the plaintext of the bind password at the moment of the search
	 * @param client   binds and searches at the server URLs
	 * @param users    finds or makes the LDAP OpenCelium user of an LDAP account
	 */
	LdapLoginStrategy(SettingReader settings, SecretProvider secrets, LdapClient client, LdapUserService users) {
		this(settings, secrets, client, users, TOTAL_WAIT);
	}

	/**
	 * @param settings  reads the LDAP configuration at each login
	 * @param secrets   reads the plaintext of the bind password at the moment of the search
	 * @param client    binds and searches at the server URLs
	 * @param users     finds or makes the LDAP OpenCelium user of an LDAP account
	 * @param totalWait the longest wait of 1 login for the LDAP servers, for the search and the bind together
	 */
	LdapLoginStrategy(SettingReader settings, SecretProvider secrets, LdapClient client, LdapUserService users,
			Duration totalWait) {
		this.settings = settings;
		this.secrets = secrets;
		this.client = client;
		this.users = users;
		this.totalWait = totalWait;
	}

	/**
	 * The LDAP login strategy as an authentication provider, for the selection of the login strategies. Each call gives
	 * a new provider. The provider is no bean: Spring Security builds a global authentication manager from an
	 * authentication provider bean, and that manager would log in a person past the selection.
	 *
	 * @return a provider that takes the name and the password of the login, and for an OpenCelium user with an LDAP
	 *         link its {@link LdapLinkedUser} as the details. The principal of its result is the {@link LdapUser}.
	 */
	public AuthenticationProvider authenticationProvider() {
		return new AuthenticationProvider() {

			@Override
			public Authentication authenticate(Authentication attempt) {
				return UsernamePasswordAuthenticationToken.authenticated(logIn(attempt), null, List.of());
			}

			@Override
			public boolean supports(Class<?> authentication) {
				return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
			}

		};
	}

	/**
	 * @param attempt the name and the password of the login, and for an OpenCelium user with an LDAP link its
	 *                {@link LdapLinkedUser} as the details
	 * @return the LDAP OpenCelium user of the login
	 * @throws BadCredentialsException    for a wrong name or LDAP password, without an LDAP configuration, and for an
	 *                                    LDAP configuration that the LDAP server refuses
	 * @throws LdapUnavailableException   when no LDAP server answers within the total wait
	 * @throws LockedException            when the login with a name finds a locked OpenCelium user by its LDAP link
	 * @throws LdapUsernameTakenException when the new OpenCelium user would get the username of another one
	 * @throws LdapEmailTakenException    when the new OpenCelium user would get the email of another one
	 */
	private LdapUser logIn(Authentication attempt) {
		if (!(attempt.getCredentials() instanceof String password) || password.isEmpty()) {
			throw wrongNameOrPassword();
		}
		Directory directory = settings.items(LdapDirectories.KEY).stream().findFirst().map(Directory::of)
			.orElseThrow(LdapLoginStrategy::wrongNameOrPassword);
		return attempt.getDetails() instanceof LdapLinkedUser linked ? logInLinkedUser(directory, linked, password)
				: logInByName(directory, attempt.getName(), password);
	}

	/** The bind with the DN of the link gets the whole total wait, because the login searches nothing. */
	private LdapUser logInLinkedUser(Directory directory, LdapLinkedUser linked, String password) {
		bindAccount(directory, linked.dn(), password, totalWait);
		return linked.user();
	}

	/** The search gets the total wait, and the bind the rest of it after the search. */
	private LdapUser logInByName(Directory directory, String name, String password) {
		long start = System.nanoTime();
		LdapAccount account = accountOf(directory, name, totalWait);
		bindAccount(directory, account.dn(), password, totalWait.minusNanos(System.nanoTime() - start));
		try {
			return users.findOrCreateByLdapLink(
					new LdapIdentity(directory.id(), account.dn(), account.username(), account.email()));
		}
		catch (UserLockedException ex) {
			throw new LockedException("The OpenCelium user of the LDAP login is locked.");
		}
		catch (UsernameTakenException ex) {
			throw new LdapUsernameTakenException();
		}
		catch (EmailTakenException ex) {
			throw new LdapEmailTakenException();
		}
	}

	/**
	 * The LDAP account of the name, from a search with the bind DN and the bind password.
	 *
	 * @param wait the longest wait of the search for the LDAP servers
	 */
	private LdapAccount accountOf(Directory directory, String name, Duration wait) {
		byte[] bindPassword = secrets.read(directory.bindPassword());
		SearchResult result;
		try {
			result = client.search(directory.serverUrls(), directory.timeout(), wait, directory.bindDn(),
					bindPassword, directory.search(), name);
		}
		finally {
			Arrays.fill(bindPassword, (byte) 0);
		}
		return switch (result) {
			case SearchResult.Found found -> found.account();
			case SearchResult.NoAccount _ -> throw wrongNameOrPassword();
			case SearchResult.Refused _ -> {
				log.warn(LdapDirectories.CONFIGURATION_WARNING);
				throw wrongNameOrPassword();
			}
			case SearchResult.NoServer _ -> throw new LdapUnavailableException();
		};
	}

	/**
	 * The bind with the DN of the LDAP account and the LDAP password; it returns only when a server accepts it.
	 *
	 * @param wait the longest wait of the bind for the LDAP servers; a wait that is not positive sends no request
	 */
	private void bindAccount(Directory directory, String dn, String password, Duration wait) {
		byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
		BindResult result;
		try {
			result = client.bind(directory.serverUrls(), directory.timeout(), wait, dn, passwordBytes);
		}
		finally {
			Arrays.fill(passwordBytes, (byte) 0);
		}
		switch (result) {
			case BindResult.Bound _ -> {
			}
			case BindResult.Refused _ -> throw wrongNameOrPassword();
			case BindResult.NoServer _ -> throw new LdapUnavailableException();
		}
	}

	/** The refusal of a wrong name or password, with a fixed text: the login strategies show 1 refusal for both. */
	private static BadCredentialsException wrongNameOrPassword() {
		return new BadCredentialsException("The name or the LDAP password is not correct.");
	}

	/**
	 * The values of the stored LDAP configuration that a login uses.
	 *
	 * @param id           the directory ID of the LDAP configuration
	 * @param bindPassword the secret reference of the bind password, never its plaintext
	 */
	private record Directory(String id, List<String> serverUrls, Duration timeout, String bindDn,
			SecretReference bindPassword, AccountSearch search) {

		/** The values of 1 stored item, in the form of the setting with the defaults of the settings service. */
		static Directory of(Map<String, Object> item) {
			List<String> serverUrls = ((List<?>) item.get(LdapDirectories.SERVER_URLS)).stream()
				.map(String.class::cast)
				.toList();
			Duration timeout = Duration.ofSeconds(((Number) item.get(LdapDirectories.TIMEOUT_SECONDS)).longValue());
			AccountSearch search = new AccountSearch((String) item.get(LdapDirectories.USER_SEARCH_BASE),
					(String) item.get(LdapDirectories.USER_SEARCH_FILTER),
					(String) item.get(LdapDirectories.USERNAME_ATTRIBUTE),
					(String) item.get(LdapDirectories.EMAIL_ATTRIBUTE));
			return new Directory((String) item.get(LdapDirectories.ID), serverUrls, timeout,
					(String) item.get(LdapDirectories.BIND_DN),
					(SecretReference) item.get(LdapDirectories.BIND_PASSWORD), search);
		}

	}

}
