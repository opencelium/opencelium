package io.opencelium.core.auth.ldap;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.auth.rolemap.RoleMap;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.settings.SettingList;
import io.opencelium.core.settings.SettingList.ItemField;
import io.opencelium.core.settings.SettingRule;
import io.opencelium.core.settings.SettingType;

/**
 * The LDAP configuration of the installation: the setting key, the form of the LDAP configuration, and the rule of the
 * LDAP login strategy for a valid value.
 * <p>
 * The rule refuses a list in which the item breaks 1 of these rules:
 * <ul>
 * <li>Each server URL uses {@code ldap} or {@code ldaps} and has a host, and after the host only a port and a {@code /}
 * at the end: the LDAP provider adds the DN of a server URL to the user search base and to the group search base, so
 * that a search looks at the wrong place.</li>
 * <li>A server URL with {@code ldap} needs the plain-LDAP option, which is off when the item does not give it: with
 * {@code ldap}, a person on the network can read the bind password and each LDAP password.</li>
 * <li>The server URLs do not mix {@code ldap} and {@code ldaps}.</li>
 * <li>The user search base is a DN: with another text, the search finds no LDAP account at each login.</li>
 * <li>The user search filter contains {@code {0}}, the place of the username: without it, the search finds the same
 * LDAP accounts for each name of a login.</li>
 * <li>Role mapping is all or nothing: the group search base, the group search filter and the role map are all there or
 * all absent. The group search base is a DN, the group search filter is an LDAP filter that contains {@code {0}}, the
 * place of the DN of the LDAP account, and the role map has at least 1 item whose group is a DN and whose role is
 * {@code ADMIN} or {@code MEMBER}.</li>
 * <li>The deployment mode is the self-host mode: the cloud mode has no LDAP login strategy, so it refuses each LDAP
 * configuration.</li>
 * </ul>
 * The rule examines the value of the change alone, so it calls no other system and writes no log.
 */
final class LdapDirectories implements SettingRule {

	static final String KEY = "ldap.directories";

	static final String ID = "id";

	static final String SERVER_URLS = "server-urls";

	static final String BIND_DN = "bind-dn";

	static final String BIND_PASSWORD = "bind-password";

	static final String USER_SEARCH_BASE = "user-search-base";

	static final String USER_SEARCH_FILTER = "user-search-filter";

	static final String USERNAME_ATTRIBUTE = "username-attribute";

	static final String EMAIL_ATTRIBUTE = "email-attribute";

	static final String PLAIN_LDAP = "plain-ldap";

	static final String TIMEOUT_SECONDS = "timeout-seconds";

	static final String GROUP_SEARCH_BASE = "group-search-base";

	static final String GROUP_SEARCH_FILTER = "group-search-filter";

	/** The timeout of an LDAP server for 1 answer when an item does not give one, in whole seconds. */
	static final int DEFAULT_TIMEOUT_SECONDS = 5;

	/**
	 * The warning in the application log while the LDAP configuration has a server URL with {@code ldap}, at each
	 * save and at each start. It is 1 line and holds no value of the configuration.
	 */
	static final String PLAIN_LDAP_WARNING = "The LDAP configuration has a server URL with ldap: the bind password"
			+ " and each LDAP password go over the network without encryption.";

	/**
	 * The warning in the application log at each LDAP login whose search finds that an LDAP configuration does not fit
	 * its LDAP directory: a refused bind DN, an error result of the user search, a user search base that is not a DN, or
	 * a user search filter that is not a filter. The login passes over that LDAP configuration, and without another one
	 * that finds the LDAP account it gets the response of a wrong name or password, so this warning is how the admin
	 * learns of the fault. The login strategy adds the directory ID of the LDAP configuration to it, the label of the
	 * admin, so that the admin knows which one to correct. It is 1 line and holds no other value of the configuration
	 * or of the login.
	 */
	static final String CONFIGURATION_WARNING = "An LDAP configuration does not fit its LDAP directory: an LDAP server"
			+ " refused the bind DN or answered the user search with an error, or the user search base or the user"
			+ " search filter is not valid. Correct the LDAP configuration.";

	/**
	 * The warning in the application log at each LDAP login whose group search an LDAP server refuses: it refuses the
	 * bind DN or the password of the bind, or it answers the group search with an error, or it stops the search at its
	 * limit of entries, or the group search base or the group search filter is not valid for it. The login fails with the
	 * response of a wrong name or password, and no OpenCelium user is made or changed, so this warning is how the admin
	 * learns of the fault. The login strategy adds the directory ID of the LDAP configuration to it. It is 1 line and
	 * holds no group, no DN, no name and no other value of the configuration or of the login.
	 */
	static final String GROUP_SEARCH_WARNING = "An LDAP server refused the bind DN or answered the group search with an"
			+ " error, or the group search base or the group search filter is not valid. The login failed. Correct the"
			+ " LDAP configuration.";

	/**
	 * The form of the LDAP configuration. The plain-LDAP option is off and the timeout is 5 seconds when an item does
	 * not give them. The bind password is the secret field, and it belongs to the server URLs: a bind password that an
	 * item keeps goes only to a server URL that it was given for. The number of server URLs has no fixed limit. Each
	 * field except the bind password has the example of a corporate directory with 1 {@code ldaps} server URL. The
	 * group search base, the group search filter and the role map are optional, have no default and come last: an item
	 * without them has no role mapping.
	 */
	static final SettingList ITEMS = new SettingList(List.of(
			new ItemField(ID, SettingType.TEXT, null, 1, 40).withExample("corp"),
			ItemField.textList(SERVER_URLS, 1, 2048, 1, Integer.MAX_VALUE)
				.withExample(List.of("ldaps://ldap.example.com:636")),
			new ItemField(BIND_DN, SettingType.TEXT, null, 1, 1024).withExample("cn=reader,dc=example,dc=com"),
			new ItemField(BIND_PASSWORD, SettingType.SECRET, null, 1, 1024),
			new ItemField(USER_SEARCH_BASE, SettingType.TEXT, null, 1, 1024).withExample("ou=people,dc=example,dc=com"),
			new ItemField(USER_SEARCH_FILTER, SettingType.TEXT, null, 1, 1024).withExample("(uid={0})"),
			new ItemField(USERNAME_ATTRIBUTE, SettingType.TEXT, null, 1, 255).withExample("uid"),
			new ItemField(EMAIL_ATTRIBUTE, SettingType.TEXT, null, 1, 255).withExample("mail"),
			new ItemField(PLAIN_LDAP, SettingType.BOOLEAN, false, 0, 0).withExample(false),
			new ItemField(TIMEOUT_SECONDS, SettingType.INTEGER, DEFAULT_TIMEOUT_SECONDS, 1, 30)
				.withExample(DEFAULT_TIMEOUT_SECONDS),
			ItemField.optional(GROUP_SEARCH_BASE, SettingType.TEXT, 1, 1024).withExample("ou=groups,dc=example,dc=com"),
			ItemField.optional(GROUP_SEARCH_FILTER, SettingType.TEXT, 1, 1024).withExample("(member={0})"),
			RoleMap.field("cn=admins,ou=groups,dc=example,dc=com")),
			ID, BIND_PASSWORD, SERVER_URLS);

	private static final String LDAP = "ldap";

	private static final String LDAPS = "ldaps";

	private final DeploymentMode mode;

	LdapDirectories(DeploymentMode mode) {
		this.mode = mode;
	}

	/**
	 * @param value the items of a change, whose form the list of the setting accepts
	 * @return {@code true} when the item passes the rules of the LDAP login strategy in the deployment mode
	 */
	@Override
	public boolean validate(Object value) {
		if (!(value instanceof List<?> directories)) {
			return false;
		}
		if (directories.isEmpty()) {
			return true;
		}
		if (mode != DeploymentMode.SELF_HOST) {
			return false;
		}
		return directories.stream()
			.allMatch(directory -> directory instanceof Map<?, ?> fields && hasValidServerUrls(fields)
					&& hasDnUserSearchBase(fields) && hasUsernamePlaceholder(fields) && hasValidRoleMapping(fields));
	}

	/**
	 * Whether an item has the whole role mapping or none of it. The 3 fields are optional in the form of the list, so
	 * the rule is the place that ties them together: a group search without a role map finds groups that give no role,
	 * and a role map without a group search never meets a group.
	 */
	private static boolean hasValidRoleMapping(Map<?, ?> directory) {
		Object base = directory.get(GROUP_SEARCH_BASE);
		Object filter = directory.get(GROUP_SEARCH_FILTER);
		Object roleMap = directory.get(RoleMap.FIELD);
		if (base == null && filter == null && roleMap == null) {
			return true;
		}
		return base instanceof String baseDn && GroupDns.isDn(baseDn) && filter instanceof String groupFilter
				&& groupFilter.contains(GroupSearch.ACCOUNT_DN_PLACEHOLDER) && LdapFilterSyntax.isFilter(groupFilter)
				&& RoleMap.isValid(roleMap, GroupDns::isDn);
	}

	/**
	 * @param item an item of the stored LDAP configurations, as the settings service reads it
	 * @return {@code true} when the item has role mapping: the group search base, the group search filter and at least 1
	 *         item of the role map
	 */
	static boolean hasRoleMapping(Map<String, Object> item) {
		return item.get(GROUP_SEARCH_BASE) instanceof String && item.get(GROUP_SEARCH_FILTER) instanceof String
				&& !RoleMap.of(item.get(RoleMap.FIELD)).items().isEmpty();
	}

	/**
	 * @param directories the items of an LDAP configuration; a value of another form has no server URL
	 * @return {@code true} when a server URL of an item uses {@code ldap}
	 */
	static boolean hasPlainServerUrl(Object directories) {
		if (!(directories instanceof List<?> items)) {
			return false;
		}
		return items.stream()
			.anyMatch(item -> item instanceof Map<?, ?> fields && fields.get(SERVER_URLS) instanceof List<?> urls
					&& urls.stream().anyMatch(url -> url instanceof String text && LDAP.equals(schemeOf(text))));
	}

	/**
	 * An item has valid server URLs when each of them has only a scheme, a host and a port, and all have the same
	 * scheme: {@code ldaps}, or {@code ldap} with the plain-LDAP option on.
	 */
	private static boolean hasValidServerUrls(Map<?, ?> directory) {
		if (!(directory.get(SERVER_URLS) instanceof List<?> urls) || urls.isEmpty()) {
			return false;
		}
		Set<String> schemes = new HashSet<>();
		for (Object url : urls) {
			if (!(url instanceof String text) || !hasOnlyHostAndPort(text) || schemeOf(text) == null) {
				return false;
			}
			schemes.add(schemeOf(text));
		}
		if (schemes.equals(Set.of(LDAPS))) {
			return true;
		}
		return schemes.equals(Set.of(LDAP)) && Boolean.TRUE.equals(directory.get(PLAIN_LDAP));
	}

	/** A user search base that is not a DN finds no LDAP account at each login. */
	private static boolean hasDnUserSearchBase(Map<?, ?> directory) {
		return directory.get(USER_SEARCH_BASE) instanceof String base && AccountSearch.dnOf(base).isPresent();
	}

	/** A user search filter without {@code {0}} finds the same LDAP accounts for each name of a login. */
	private static boolean hasUsernamePlaceholder(Map<?, ?> directory) {
		return directory.get(USER_SEARCH_FILTER) instanceof String filter
				&& filter.contains(AccountSearch.USERNAME_PLACEHOLDER);
	}

	/** @return the scheme of the text in lower case, or {@code null} when the text is not a URL with a scheme */
	private static String schemeOf(String text) {
		try {
			String scheme = new URI(text).getScheme();
			return scheme == null ? null : scheme.toLowerCase(Locale.ROOT);
		}
		catch (URISyntaxException ex) {
			return null;
		}
	}

	/**
	 * @return {@code true} when the text is a URL with a host and without a user name, a path, a query and a fragment;
	 *         a path of 1 {@code /} holds no DN, so it is permitted
	 */
	private static boolean hasOnlyHostAndPort(String text) {
		try {
			URI url = new URI(text);
			return url.getHost() != null && url.getRawUserInfo() == null
					&& (url.getRawPath().isEmpty() || "/".equals(url.getRawPath())) && url.getRawQuery() == null
					&& url.getRawFragment() == null;
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

}
