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

public final class LdapLoginStrategy {

	private static final Log log = LogFactory.getLog(LdapLoginStrategy.class);

	/**
	 * Starts when the login has its place, and limits the time that the login holds it, whatever the server URLs and
	 * the timeouts of the setting are.
	 */
	private static final Duration TOTAL_WAIT = Duration.ofSeconds(30);

	private final SettingReader settings;

	private final SecretProvider secrets;

	private final LdapClient client;

	private final LdapUserService users;

	private final LoginPlaces places;

	private final Duration totalWait;

	LdapLoginStrategy(SettingReader settings, SecretProvider secrets, LdapClient client, LdapUserService users,
			LoginPlaces places) {
		this(settings, secrets, client, users, places, TOTAL_WAIT);
	}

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
	 * Must be no bean: Spring Security builds a global authentication manager from an authentication provider bean, and
	 * that manager would log in a person past the selection of the login strategy.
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

	private LdapUser inAPlace(Supplier<LdapUser> login) {
		try {
			return places.inAPlace(login);
		}
		catch (LoginPlacesBusyException ex) {
			throw new LdapBusyException();
		}
	}

	/**
	 * Does not search for the name: another LDAP account that has the name now must not log in as this OpenCelium user.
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
					// The search goes on after a refused bind: else, while a later directory has no answer, a known
					// name with a wrong password would get 401 and an unknown name 503.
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
				// No 503: a known OpenCelium user with a wrong password gets 401, so 503 for an unknown name would show
				// which names exist.
				case SearchResult.Refused _ ->
					log.warn(LdapDirectories.CONFIGURATION_WARNING + " Directory ID: " + directory.id());
				case SearchResult.NoServer _ -> skipped = true;
			}
		}
		throw skipped ? new LdapUnavailableException() : wrongNameOrPassword();
	}

	private LdapUser userOf(Directory directory, LdapAccount account, Duration wait) {
		var identity = new LdapIdentity(directory.id(), account.dn(), account.username(), account.email());
		if (!directory.hasRoleMapping()) {
			return userOf(identity, null);
		}
		return userOf(identity, rolesOf(directory, account.dn(), wait));
	}

	/** {@code roles} is {@code null} without role mapping: an OpenCelium user that exists then keeps its roles. */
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

	private Duration restOf(long start) {
		return totalWait.minusNanos(System.nanoTime() - start);
	}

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

	private BindResult bind(Directory directory, String dn, String password, Duration wait) {
		byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
		try {
			return client.bind(directory.serverUrls(), directory.timeout(), wait, dn, passwordBytes);
		}
		finally {
			Arrays.fill(passwordBytes, (byte) 0);
		}
	}

	private static BadCredentialsException wrongNameOrPassword() {
		return new BadCredentialsException("The name or the LDAP password is not correct.");
	}

	private record Directory(String id, List<String> serverUrls, Duration timeout, String bindDn,
			SecretReference bindPassword, AccountSearch search, GroupSearch groupSearch, RoleMap roleMap) {

		boolean hasRoleMapping() {
			return groupSearch != null;
		}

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
