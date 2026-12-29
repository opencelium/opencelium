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

	static final int DEFAULT_TIMEOUT_SECONDS = 5;

	static final String PLAIN_LDAP_WARNING = "The LDAP configuration has a server URL with ldap: the bind password"
			+ " and each LDAP password go over the network without encryption.";

	static final String CONFIGURATION_WARNING = "An LDAP configuration does not fit its LDAP directory: an LDAP server"
			+ " refused the bind DN or answered the user search with an error, or the user search base or the user"
			+ " search filter is not valid. Correct the LDAP configuration.";

	static final String GROUP_SEARCH_WARNING = "An LDAP server refused the bind DN or answered the group search with an"
			+ " error, or the group search base or the group search filter is not valid. The login failed. Correct the"
			+ " LDAP configuration.";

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

	static boolean hasRoleMapping(Map<String, Object> item) {
		return item.get(GROUP_SEARCH_BASE) instanceof String && item.get(GROUP_SEARCH_FILTER) instanceof String
				&& !RoleMap.of(item.get(RoleMap.FIELD)).items().isEmpty();
	}

	static boolean hasPlainServerUrl(Object directories) {
		if (!(directories instanceof List<?> items)) {
			return false;
		}
		return items.stream()
			.anyMatch(item -> item instanceof Map<?, ?> fields && fields.get(SERVER_URLS) instanceof List<?> urls
					&& urls.stream().anyMatch(url -> url instanceof String text && LDAP.equals(schemeOf(text))));
	}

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

	private static boolean hasDnUserSearchBase(Map<?, ?> directory) {
		return directory.get(USER_SEARCH_BASE) instanceof String base && AccountSearch.dnOf(base).isPresent();
	}

	private static boolean hasUsernamePlaceholder(Map<?, ?> directory) {
		return directory.get(USER_SEARCH_FILTER) instanceof String filter
				&& filter.contains(AccountSearch.USERNAME_PLACEHOLDER);
	}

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
	 * The LDAP provider reads the path of a server URL as a DN and adds it to the search base, so a search would look
	 * at the wrong place.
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
