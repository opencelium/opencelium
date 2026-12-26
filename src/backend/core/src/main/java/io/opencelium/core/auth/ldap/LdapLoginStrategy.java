package io.opencelium.core.auth.ldap;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.auth.rolemap.RoleMap;
import io.opencelium.core.auth.shared.LoginPlaces;
import io.opencelium.core.auth.shared.LoginPlacesBusyException;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.EmailTakenException;
import io.opencelium.core.user.LdapIdentity;
import io.opencelium.core.user.LdapUser;
import io.opencelium.core.user.LdapUserService;
import io.opencelium.core.user.MappedRoles;
import io.opencelium.core.user.UserLockedException;
import io.opencelium.core.user.UsernameTakenException;

/**
 * The LDAP login strategy: it logs in a person with the username and the LDAP password of an LDAP account, and gives
 * the {@link LdapUser} of the LDAP account. It reads the LDAP configurations at each login, so that a change applies at
 * the next login on each core instance. The selection of the login strategies uses it through
 * {@link #authenticationProvider()}.
 * <ul>
 * <li>For a name without an OpenCelium user, it searches the LDAP account of the name in the LDAP configurations in the
 * order of the list, each with its own bind DN. Only the first LDAP configuration that finds exactly 1 LDAP account
 * binds, with the DN of that LDAP account and the LDAP password. Then the strategy finds or makes the LDAP OpenCelium
 * user of the directory ID of that LDAP configuration and the DN, so the same DN in 2 LDAP directories is 2 LDAP
 * accounts.</li>
 * <li>For an OpenCelium user with an LDAP link, an {@link LdapLinkedUser} in the details of the attempt, it binds only
 * with the DN of the link at the LDAP configuration of the directory ID of the link, and searches nothing. Thus an LDAP
 * account with another DN, or of another LDAP directory, never logs in as that user. Without the LDAP configuration of
 * that directory ID no request goes out.</li>
 * </ul>
 * A wrong LDAP password, no LDAP configuration that finds exactly 1 LDAP account for the name, no LDAP configuration
 * and an empty password get the refusal of a wrong name or password. Without an LDAP configuration or with an empty
 * password, no request goes to an LDAP directory. An LDAP configuration that does not fit its LDAP directory finds no
 * LDAP account, so that the response does not show which names exist: an LDAP server that refuses the bind DN or
 * answers the search with an error, a user search base that is not a DN, and a user search filter that is not a
 * filter. It writes {@link LdapDirectories#CONFIGURATION_WARNING} with the directory ID to the application log for the
 * admin, and the search goes on with the next LDAP configuration. A wrong LDAP password never writes it.
 * <p>
 * An LDAP configuration without an answer of its LDAP servers can hold the LDAP account of the name, so the search
 * skips it and goes on. A login that fails after such a skip gets {@link LdapUnavailableException} and not the refusal
 * of a wrong name or password: the person can have given the LDAP password of the skipped LDAP directory. After a
 * refused bind the search still goes on with the next LDAP configurations, but binds at none of them. Thus a wrong
 * LDAP password and a name without an LDAP account get the same status code: else, while a later LDAP configuration
 * has no answer, 401 or 503 would show which names an earlier one has. A bind without an answer gets
 * {@link LdapUnavailableException} too.
 * <p>
 * The login with a name refuses, after the correct LDAP password, the OpenCelium user of the LDAP link that is locked
 * with {@link LockedException}, as the local login refuses a locked user. It refuses to make a new OpenCelium user with
 * the username or the email of another OpenCelium user with {@link LdapUsernameTakenException} or
 * {@link LdapEmailTakenException}. For an OpenCelium user with an LDAP link in the details of the attempt, the selection
 * of the login strategies examines the lock, because it read that user.
 * <p>
 * An LDAP configuration with role mapping also gives the roles of the person. After the correct bind, the strategy
 * searches the groups of the LDAP account with the bind DN of the LDAP configuration, calculates the roles from the
 * groups and the role map, and gives only the roles to the user feature, which sets them. No group goes past the
 * strategy. A group search that an LDAP server refuses, for the bind DN or with an error, starts no session and makes no
 * OpenCelium user: the login gets the refusal of a wrong name or password, and the strategy writes
 * {@link LdapDirectories#GROUP_SEARCH_WARNING} with the directory ID to the application log. A group search without an
 * answer of an LDAP server gets {@link LdapUnavailableException}. An LDAP configuration without role mapping does no
 * group search.
 * <p>
 * 1 login waits for the LDAP servers at most a total wait, for the searches of all LDAP configurations, the bind and the
 * group search together: each search and the bind get only the rest of the total wait. When the total wait ends before the login
 * has its answer, the login gets {@link LdapUnavailableException}. Thus the total wait limits the time of 1 login,
 * whatever the number of LDAP configurations, their server URLs and their timeout.
 * <p>
 * Only a limited number of logins waits for the LDAP servers at the same time ({@link LoginPlaces}). The short wait for a
 * place comes before the total wait. A login that gets no place gets {@link LdapBusyException} before the first request,
 * whatever its name and password are. A login that sends no request needs no place, so an installation without an LDAP
 * configuration never gives that refusal.
 * <p>
 * The bind password and the LDAP password exist as bytes only for the requests, and the strategy zeroes them after
 * use, also after an error. No refusal and no log line holds a value of the login, and only the warning holds a value
 * of the LDAP configuration: its directory ID.
 */
public final class LdapLoginStrategy {

	private static final Log log = LogFactory.getLog(LdapLoginStrategy.class);

	/**
	 * The total wait of 1 LDAP login for the LDAP servers, after the login got its place. It is a value of the code and
	 * not a setting, so that no change of a setting makes it longer.
	 */
	private static final Duration TOTAL_WAIT = Duration.ofSeconds(30);

	private final SettingReader settings;

	private final SecretProvider secrets;

	private final LdapClient client;

	private final LdapUserService users;

	private final LoginPlaces places;

	private final Duration totalWait;

	/**
	 * A strategy with the total wait of the code for each login.
	 *
	 * @param settings reads the LDAP configuration at each login
	 * @param secrets  reads the plaintext of the bind password at the moment of the search
	 * @param client   binds and searches at the server URLs
	 * @param users    finds or makes the LDAP OpenCelium user of an LDAP account
	 * @param places   the places of the logins that wait for the LDAP servers
	 */
	LdapLoginStrategy(SettingReader settings, SecretProvider secrets, LdapClient client, LdapUserService users,
			LoginPlaces places) {
		this(settings, secrets, client, users, places, TOTAL_WAIT);
	}

	/**
	 * @param settings  reads the LDAP configuration at each login
	 * @param secrets   reads the plaintext of the bind password at the moment of the search
	 * @param client    binds and searches at the server URLs
	 * @param users     finds or makes the LDAP OpenCelium user of an LDAP account
	 * @param places    the places of the logins that wait for the LDAP servers
	 * @param totalWait the longest wait of 1 login for the LDAP servers, for the search and the bind together
	 */
	LdapLoginStrategy(SettingReader settings, SecretProvider secrets, LdapClient client, LdapUserService users,
			LoginPlaces places, Duration totalWait) {
		this.settings = settings;
		this.secrets = secrets;
		this.client = client;
		this.users = users;
		this.places = places;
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
	 * @throws BadCredentialsException    for a wrong name or LDAP password, without an LDAP configuration, and without
	 *                                    the LDAP configuration of the directory ID of an LDAP link
	 * @throws LdapBusyException          when the login got no place, before a request to an LDAP server
	 * @throws LdapUnavailableException   when the login fails after an LDAP configuration without an answer, also at
	 *                                    the end of the total wait
	 * @throws LockedException            when the login with a name finds a locked OpenCelium user by its LDAP link
	 * @throws LdapUsernameTakenException when the new OpenCelium user would get the username of another one
	 * @throws LdapEmailTakenException    when the new OpenCelium user would get the email of another one
	 */
	private LdapUser logIn(Authentication attempt) {
		if (!(attempt.getCredentials() instanceof String password) || password.isEmpty()) {
			throw wrongNameOrPassword();
		}
		List<Directory> directories = settings.items(LdapDirectories.KEY).stream().map(Directory::of).toList();
		if (attempt.getDetails() instanceof LdapLinkedUser linked) {
			Directory directory = directories.stream()
				.filter(candidate -> candidate.id().equals(linked.directoryId()))
				.findFirst()
				.orElseThrow(LdapLoginStrategy::wrongNameOrPassword);
			return inAPlace(() -> logInLinkedUser(directory, linked, password));
		}
		if (directories.isEmpty()) {
			throw wrongNameOrPassword();
		}
		return inAPlace(() -> logInByName(directories, attempt.getName(), password));
	}

	/** Does the part of the login that sends requests to the LDAP servers. The total wait starts in the place. */
	private LdapUser inAPlace(Supplier<LdapUser> login) {
		try {
			return places.inAPlace(login);
		}
		catch (LoginPlacesBusyException ex) {
			throw new LdapBusyException();
		}
	}

	/**
	 * The bind with the DN of the link at the LDAP configuration of its directory ID. It gets the whole total wait,
	 * because the login searches nothing before it. With role mapping, the group search gets the rest of the total wait,
	 * and the user feature sets the roles of the OpenCelium user of the link.
	 */
	private LdapUser logInLinkedUser(Directory directory, LdapLinkedUser linked, String password) {
		long start = System.nanoTime();
		switch (bind(directory, linked.dn(), password, totalWait)) {
			case BindResult.Bound _ -> {
			}
			case BindResult.Refused _ -> throw wrongNameOrPassword();
			case BindResult.NoServer _ -> throw new LdapUnavailableException();
		}
		if (!directory.hasRoleMapping()) {
			return linked.user();
		}
		MappedRoles roles = rolesOf(directory, linked.dn(), restOf(start));
		return userOf(new LdapIdentity(directory.id(), linked.dn(), linked.user().username(), null), roles);
	}

	/**
	 * The searches of the LDAP configurations in the order of the list. Only the first one that finds exactly 1 LDAP
	 * account binds. After a refused bind the later LDAP configurations get the search alone, so that the login finds
	 * out if one of them has no answer. Each search and the bind get the rest of the total wait, and an LDAP
	 * configuration after its end gets no request.
	 */
	private LdapUser logInByName(List<Directory> directories, String name, String password) {
		long start = System.nanoTime();
		boolean skipped = false;
		boolean refused = false;
		for (Directory directory : directories) {
			Duration rest = totalWait.minusNanos(System.nanoTime() - start);
			if (!rest.isPositive() || Thread.currentThread().isInterrupted()) {
				throw new LdapUnavailableException();
			}
			switch (search(directory, name, rest)) {
				case SearchResult.Found found -> {
					if (refused) {
						continue;
					}
					Duration bindWait = totalWait.minusNanos(System.nanoTime() - start);
					switch (bind(directory, found.account().dn(), password, bindWait)) {
						case BindResult.Bound _ -> {
							return userOf(directory, found.account(), restOf(start));
						}
						case BindResult.Refused _ -> refused = true;
						case BindResult.NoServer _ -> throw new LdapUnavailableException();
					}
				}
				case SearchResult.NoAccount _ -> {
				}
				case SearchResult.Refused _ ->
					log.warn(LdapDirectories.CONFIGURATION_WARNING + " Directory ID: " + directory.id());
				case SearchResult.NoServer _ -> skipped = true;
			}
		}
		throw skipped ? new LdapUnavailableException() : wrongNameOrPassword();
	}

	/**
	 * The LDAP OpenCelium user of the directory ID of the LDAP configuration and the DN of the LDAP account, after the
	 * bind of the LDAP account. With role mapping, the user feature also sets the roles of the groups of the LDAP
	 * account.
	 *
	 * @param wait the longest wait of the group search for the LDAP servers
	 */
	private LdapUser userOf(Directory directory, LdapAccount account, Duration wait) {
		var identity = new LdapIdentity(directory.id(), account.dn(), account.username(), account.email());
		if (!directory.hasRoleMapping()) {
			return userOf(identity, null);
		}
		return userOf(identity, rolesOf(directory, account.dn(), wait));
	}

	/**
	 * The LDAP OpenCelium user of the LDAP account.
	 *
	 * @param roles the roles of the role mapping, or {@code null} for an LDAP configuration without role mapping
	 */
	private LdapUser userOf(LdapIdentity identity, MappedRoles roles) {
		try {
			return roles == null ? users.findOrCreateByLdapLink(identity)
					: users.findOrCreateByLdapLink(identity, roles);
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
	 * The roles of the person of the LDAP account from the groups that the group search finds, with the bind DN and the
	 * bind password of the LDAP configuration. The groups stay in this method: only the roles leave it.
	 *
	 * @param accountDn the DN of the LDAP account whose groups the search finds
	 * @param wait      the longest wait of the group search for the LDAP servers
	 * @throws BadCredentialsException  when an LDAP server refuses the group search; the warning names the directory ID
	 * @throws LdapUnavailableException when no LDAP server answers the group search
	 */
	private MappedRoles rolesOf(Directory directory, String accountDn, Duration wait) {
		byte[] bindPassword = secrets.read(directory.bindPassword());
		GroupSearchResult result;
		try {
			result = client.searchGroups(directory.serverUrls(), directory.timeout(), wait, directory.bindDn(),
					bindPassword, directory.groupSearch(), accountDn);
		}
		finally {
			Arrays.fill(bindPassword, (byte) 0);
		}
		return switch (result) {
			case GroupSearchResult.Groups groups -> new MappedRoles(
					directory.roleMap().rolesOf(groups.dns(), GroupDns::sameGroup), groups.dns().isEmpty());
			case GroupSearchResult.Refused _ -> {
				log.warn(LdapDirectories.GROUP_SEARCH_WARNING + " Directory ID: " + directory.id());
				throw wrongNameOrPassword();
			}
			case GroupSearchResult.NoServer _ -> throw new LdapUnavailableException();
		};
	}

	/** The rest of the total wait of a login that started at the time; it is not positive after the end. */
	private Duration restOf(long start) {
		return totalWait.minusNanos(System.nanoTime() - start);
	}

	/**
	 * The search for the LDAP account of the name at the LDAP configuration, with its bind DN and its bind password.
	 *
	 * @param wait the longest wait of the search for the LDAP servers
	 */
	private SearchResult search(Directory directory, String name, Duration wait) {
		byte[] bindPassword = secrets.read(directory.bindPassword());
		try {
			return client.search(directory.serverUrls(), directory.timeout(), wait, directory.bindDn(), bindPassword,
					directory.search(), name);
		}
		finally {
			Arrays.fill(bindPassword, (byte) 0);
		}
	}

	/**
	 * The bind with the DN of the LDAP account and the LDAP password at the LDAP configuration.
	 *
	 * @param wait the longest wait of the bind for the LDAP servers; a wait that is not positive sends no request
	 */
	private BindResult bind(Directory directory, String dn, String password, Duration wait) {
		byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
		try {
			return client.bind(directory.serverUrls(), directory.timeout(), wait, dn, passwordBytes);
		}
		finally {
			Arrays.fill(passwordBytes, (byte) 0);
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
	 * @param groupSearch  the group search, or {@code null} when the LDAP configuration has no role mapping
	 * @param roleMap      the role map; without items when the LDAP configuration has no role mapping
	 */
	private record Directory(String id, List<String> serverUrls, Duration timeout, String bindDn,
			SecretReference bindPassword, AccountSearch search, GroupSearch groupSearch, RoleMap roleMap) {

		/** Whether the roles of a login come from the groups of the LDAP account. */
		boolean hasRoleMapping() {
			return groupSearch != null;
		}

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
			GroupSearch groupSearch = LdapDirectories.hasRoleMapping(item)
					? new GroupSearch((String) item.get(LdapDirectories.GROUP_SEARCH_BASE),
							(String) item.get(LdapDirectories.GROUP_SEARCH_FILTER))
					: null;
			return new Directory((String) item.get(LdapDirectories.ID), serverUrls, timeout,
					(String) item.get(LdapDirectories.BIND_DN),
					(SecretReference) item.get(LdapDirectories.BIND_PASSWORD), search, groupSearch,
					RoleMap.of(item.get(RoleMap.FIELD)));
		}

	}

}
