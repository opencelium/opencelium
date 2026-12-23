package io.opencelium.core.auth.ldap;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.settings.SettingList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rule of the LDAP login strategy for the LDAP configuration of a change: each server URL uses {@code ldap} or
 * {@code ldaps} and has only a host and a port after it, a server URL with {@code ldap} needs the plain-LDAP option,
 * which is off by default, a list of server URLs does not mix {@code ldap} and {@code ldaps}, the user search base is a
 * DN, the user search filter contains {@code {0}}, and the cloud mode has no LDAP configuration. The items of the cases
 * have the form of a change that the list of the setting accepts.
 * <p>
 * The warning of the save and of the start depends only on whether a server URL has {@code ldap}: a configuration
 * with only {@code ldaps} server URLs gets no warning.
 * <p>
 * Each field of the LDAP configuration except the bind password has an example for the template of the settings API,
 * and an LDAP configuration made of the examples passes the rule: a corporate directory with 1 {@code ldaps} server
 * URL and the plain-LDAP option off, with role mapping. The 3 fields of role mapping come after the other fields.
 * <p>
 * Role mapping needs the group search base, the group search filter and a role map together: the rule refuses a
 * group search base or a group search filter alone, a group search without a role map, and a role map without a
 * group search. The group search base is a DN, and the group search filter is an LDAP filter with {@code {0}}, the
 * place of the DN of the LDAP account. Each group of the role map is a DN, and each role is {@code ADMIN} or
 * {@code MEMBER}.
 */
class LdapDirectoriesTest {

	private static final String LDAPS_URL = "ldaps://dir1.example.com:636";

	private static final String SECOND_LDAPS_URL = "ldaps://dir2.example.com:636";

	private static final String LDAP_URL = "ldap://dir1.example.com:389";

	private static final String SECOND_LDAP_URL = "ldap://dir2.example.com:389";

	private static final String ADMINS_DN = "cn=admins,ou=groups,dc=example,dc=com";

	private static final String STAFF_DN = "cn=staff,ou=groups,dc=example,dc=com";

	private final LdapDirectories selfHost = new LdapDirectories(DeploymentMode.SELF_HOST);

	@Test
	void validateAcceptsTheConfigurationWhenEachServerUrlHasLdaps() {
		assertThat(selfHost.validate(List.of(directory(List.of(LDAPS_URL), false)))).isTrue();
		assertThat(selfHost.validate(List.of(directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), false)))).isTrue();
	}

	@Test
	void validateAcceptsTheEmptyListWhenTheModeIsSelfHost() {
		assertThat(selfHost.validate(List.of())).isTrue();
	}

	@Test
	void validateRefusesAServerUrlWhenItHasAnotherSchemeOrNone() {
		for (String url : new String[] { "http://dir1.example.com:389", "https://dir1.example.com",
				"ldapi://dir1.example.com", "dir1.example.com:636" }) {
			assertThat(selfHost.validate(List.of(directory(List.of(url), false)))).as("the server URL %s", url)
				.isFalse();
			assertThat(selfHost.validate(List.of(directory(List.of(url), true))))
				.as("the server URL %s with the plain-LDAP option", url)
				.isFalse();
		}
	}

	@Test
	void validateRefusesAServerUrlWhenItHasNoHost() {
		for (String url : new String[] { "ldaps:///dc=example,dc=com", "ldaps:dc=example" }) {
			assertThat(selfHost.validate(List.of(directory(List.of(url), false)))).as("the server URL %s", url)
				.isFalse();
		}
		for (String url : new String[] { "ldap:///dc=example,dc=com", "ldap:dc=example" }) {
			assertThat(selfHost.validate(List.of(directory(List.of(url), true))))
				.as("the server URL %s with the plain-LDAP option", url)
				.isFalse();
		}
	}

	/**
	 * The LDAP provider of the JDK reads a space in a server URL as the start of a second server URL, so such a text
	 * would send the bind password to a second server in 1 request.
	 */
	@Test
	void validateRefusesAServerUrlWhenItHasASpace() {
		for (String url : new String[] { LDAPS_URL + " " + SECOND_LDAPS_URL, LDAPS_URL + " ", " " + LDAPS_URL }) {
			assertThat(selfHost.validate(List.of(directory(List.of(url), false)))).as("the server URL \"%s\"", url)
				.isFalse();
		}
		assertThat(selfHost.validate(List.of(directory(List.of(LDAP_URL + " " + SECOND_LDAP_URL), true))))
			.as("2 ldap server URLs in 1 text with the plain-LDAP option")
			.isFalse();
	}

	/**
	 * The LDAP provider of the JDK adds the DN of a server URL to each search base, so a search base that is a whole DN
	 * would be there with the base of the directory 2 times, and each login would fail.
	 */
	@Test
	void validateRefusesAServerUrlWhenItHasMoreThanTheHostAndThePort() {
		for (String rest : new String[] { "/dc=example,dc=com", "/dc=example,dc=com/", "/people", "/%20", "//", "?uid",
				"/?uid", "/??sub", "?", "#top", "/#top" }) {
			assertThat(selfHost.validate(List.of(directory(List.of(LDAPS_URL + rest), false))))
				.as("the server URL %s", LDAPS_URL + rest)
				.isFalse();
			assertThat(selfHost.validate(List.of(directory(List.of(LDAP_URL + rest), true))))
				.as("the server URL %s with the plain-LDAP option", LDAP_URL + rest)
				.isFalse();
		}
		assertThat(selfHost.validate(List.of(directory(List.of("ldaps://reader@dir1.example.com:636"), false))))
			.as("a server URL with a user name")
			.isFalse();
		assertThat(selfHost
			.validate(List.of(directory(List.of(LDAPS_URL, SECOND_LDAPS_URL + "/dc=example,dc=com"), false))))
			.as("a DN in the second server URL")
			.isFalse();
	}

	@Test
	void validateAcceptsAServerUrlWhenItHasNoPortOrASlashAtTheEnd() {
		for (String url : new String[] { "ldaps://dir1.example.com", "ldaps://dir1.example.com/", LDAPS_URL + "/",
				"ldaps://[2001:db8::1]:636" }) {
			assertThat(selfHost.validate(List.of(directory(List.of(url), false)))).as("the server URL %s", url)
				.isTrue();
		}
	}

	@Test
	void validateRefusesTheConfigurationWhenOneOfTwoServerUrlsHasAnotherScheme() {
		assertThat(selfHost.validate(List.of(directory(List.of(LDAPS_URL, "https://dir2.example.com"), false))))
			.isFalse();
	}

	@Test
	void validateRefusesAnLdapServerUrlWhenThePlainLdapOptionIsOff() {
		assertThat(selfHost.validate(List.of(directory(List.of(LDAP_URL), false)))).isFalse();
	}

	@Test
	void validateRefusesAnLdapServerUrlWhenTheItemDoesNotGiveThePlainLdapOption() {
		Map<String, Object> directory = directory(List.of(LDAP_URL), false);
		directory.remove("plain-ldap");

		assertThat(selfHost.validate(List.of(directory))).isFalse();
	}

	@Test
	void validateAcceptsAnLdapServerUrlWhenThePlainLdapOptionIsOn() {
		assertThat(selfHost.validate(List.of(directory(List.of(LDAP_URL), true)))).isTrue();
		assertThat(selfHost.validate(List.of(directory(List.of(LDAP_URL, SECOND_LDAP_URL), true)))).isTrue();
	}

	@Test
	void validateAcceptsLdapsServerUrlsWhenThePlainLdapOptionIsOn() {
		assertThat(selfHost.validate(List.of(directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), true)))).isTrue();
	}

	@Test
	void validateRefusesTheServerUrlsWhenTheyHaveLdapAndLdaps() {
		assertThat(selfHost.validate(List.of(directory(List.of(LDAPS_URL, SECOND_LDAP_URL), true)))).isFalse();
		assertThat(selfHost.validate(List.of(directory(List.of(LDAP_URL, SECOND_LDAPS_URL), true)))).isFalse();
	}

	/**
	 * A user search base that is not a DN finds no LDAP account at each login. The forms with a bad escape or a bad hex
	 * value are in the list, because the JDK refuses them with another type of error than the other forms.
	 */
	@Test
	void validateRefusesTheConfigurationWhenTheUserSearchBaseIsNotADn() {
		for (String base : new String[] { "people", "ldap://dir2.example.com/ou=people,dc=example,dc=com",
				"ou=pe\\zz,dc=example,dc=com", "ou=pe\\2,dc=example,dc=com", "ou=#zz,dc=example,dc=com", "ou=pe\\" }) {
			Map<String, Object> directory = directory(List.of(LDAPS_URL), false);
			directory.put("user-search-base", base);

			assertThat(selfHost.validate(List.of(directory))).as("the user search base %s", base).isFalse();
		}
	}

	@Test
	void validateAcceptsAUserSearchBaseWhenAValueHasASlashAnEscapedCommaOrAHexValue() {
		for (String base : new String[] { "ou=R/D,dc=example,dc=com", "ou=Sales\\, East,dc=example,dc=com",
				"ou=#04024869,dc=example,dc=com" }) {
			Map<String, Object> directory = directory(List.of(LDAPS_URL), false);
			directory.put("user-search-base", base);

			assertThat(selfHost.validate(List.of(directory))).as("the user search base %s", base).isTrue();
		}
	}

	/**
	 * A user search filter without {@code {0}} finds the same LDAP accounts for each name of a login, so each name
	 * would log in to the same LDAP account, or no name would log in.
	 */
	@Test
	void validateRefusesTheConfigurationWhenTheUserSearchFilterHasNoUsernamePlaceholder() {
		for (String filter : new String[] { "(objectClass=person)", "(uid=0)", "(uid={1})" }) {
			Map<String, Object> directory = directory(List.of(LDAPS_URL), false);
			directory.put("user-search-filter", filter);

			assertThat(selfHost.validate(List.of(directory))).as("the user search filter %s", filter).isFalse();
		}
	}

	@Test
	void validateAcceptsAUserSearchFilterWhenItHasTheUsernamePlaceholderTwice() {
		Map<String, Object> directory = directory(List.of(LDAPS_URL), false);
		directory.put("user-search-filter", "(|(uid={0})(mail={0}))");

		assertThat(selfHost.validate(List.of(directory))).isTrue();
	}

	@Test
	void problemOfGivesInvalidValueWhenAServerUrlHasLdapAndThePlainLdapOptionIsOff() {
		assertThat(selfHost.problemOf(List.of(directory(List.of(LDAP_URL), false)), null)).contains("invalid-value");
	}

	@Test
	void validateRefusesTheConfigurationWhenTheModeIsCloud() {
		var cloud = new LdapDirectories(DeploymentMode.CLOUD);

		assertThat(cloud.validate(List.of(directory(List.of(LDAPS_URL), false)))).isFalse();
	}

	@Test
	void hasPlainServerUrlIsFalseWhenEachServerUrlHasLdaps() {
		assertThat(LdapDirectories.hasPlainServerUrl(List.of(directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), true))))
			.isFalse();
	}

	@Test
	void hasPlainServerUrlIsTrueWhenAServerUrlHasLdap() {
		assertThat(LdapDirectories.hasPlainServerUrl(List.of(directory(List.of(LDAP_URL), true)))).isTrue();
		assertThat(LdapDirectories.hasPlainServerUrl(List.of(directory(List.of(LDAP_URL, SECOND_LDAP_URL), true))))
			.isTrue();
	}

	@Test
	void problemOfGivesInvalidValueWhenTheModeIsCloud() {
		var cloud = new LdapDirectories(DeploymentMode.CLOUD);

		assertThat(cloud.problemOf(List.of(directory(List.of(LDAPS_URL), false)), null)).contains("invalid-value");
	}

	@Test
	void itemsHaveAnExampleForEachFieldAndNullWhenTheFieldIsTheBindPassword() {
		Map<String, Object> examples = examplesOf(LdapDirectories.ITEMS);

		assertThat(examples).containsEntry("bind-password", null);
		examples.remove("bind-password");
		assertThat(examples).as("the examples of the fields that are not a secret").isNotEmpty()
			.doesNotContainValue(null);
	}

	@Test
	void validateAcceptsTheItemOfTheExamplesWhenTheModeIsSelfHost() {
		Map<String, Object> item = examplesOf(LdapDirectories.ITEMS);
		item.remove("bind-password");

		assertThat(selfHost.validate(List.of(item))).isTrue();
	}

	@Test
	void itemsHaveTheExampleOfACorporateLdapsDirectoryInTheOrderOfTheFields() {
		Map<String, Object> expected = new LinkedHashMap<>();
		expected.put("id", "corp");
		expected.put("server-urls", List.of("ldaps://ldap.example.com:636"));
		expected.put("bind-dn", "cn=reader,dc=example,dc=com");
		expected.put("bind-password", null);
		expected.put("user-search-base", "ou=people,dc=example,dc=com");
		expected.put("user-search-filter", "(uid={0})");
		expected.put("username-attribute", "uid");
		expected.put("email-attribute", "mail");
		expected.put("plain-ldap", false);
		expected.put("timeout-seconds", 5);
		expected.put("group-search-base", "ou=groups,dc=example,dc=com");
		expected.put("group-search-filter", "(member={0})");
		expected.put("role-map", List.of(Map.of("group", "cn=admins,ou=groups,dc=example,dc=com", "role", "ADMIN")));

		assertThat(examplesOf(LdapDirectories.ITEMS)).containsExactlyEntriesOf(expected);
	}

	@Test
	void validateRefusesTheConfigurationWhenItHasTheGroupSearchBaseOrTheGroupSearchFilterAlone() {
		Map<String, Object> baseAlone = withRoleMapping(directory(List.of(LDAPS_URL), false));
		baseAlone.remove("group-search-filter");
		Map<String, Object> filterAlone = withRoleMapping(directory(List.of(LDAPS_URL), false));
		filterAlone.remove("group-search-base");
		Map<String, Object> baseAloneWithoutRoleMap = new LinkedHashMap<>(baseAlone);
		baseAloneWithoutRoleMap.remove("role-map");
		Map<String, Object> filterAloneWithoutRoleMap = new LinkedHashMap<>(filterAlone);
		filterAloneWithoutRoleMap.remove("role-map");

		assertThat(selfHost.validate(List.of(baseAlone))).as("the base alone, with a role map").isFalse();
		assertThat(selfHost.validate(List.of(filterAlone))).as("the filter alone, with a role map").isFalse();
		assertThat(selfHost.validate(List.of(baseAloneWithoutRoleMap))).as("the base alone").isFalse();
		assertThat(selfHost.validate(List.of(filterAloneWithoutRoleMap))).as("the filter alone").isFalse();
	}

	@Test
	void validateRefusesTheConfigurationWhenTheGroupSearchBaseIsNotADn() {
		for (String base : new String[] { "groups", "ldap://dir1.example.com/ou=groups,dc=example,dc=com" }) {
			Map<String, Object> directory = withRoleMapping(directory(List.of(LDAPS_URL), false));
			directory.put("group-search-base", base);

			assertThat(selfHost.validate(List.of(directory))).as("the group search base %s", base).isFalse();
		}
	}

	@Test
	void validateRefusesTheConfigurationWhenTheGroupSearchFilterIsNotAFilter() {
		for (String filter : new String[] { "(member={0}", "((member={0})" }) {
			Map<String, Object> directory = withRoleMapping(directory(List.of(LDAPS_URL), false));
			directory.put("group-search-filter", filter);

			assertThat(selfHost.validate(List.of(directory))).as("the group search filter %s", filter).isFalse();
		}
	}

	@Test
	void validateRefusesTheConfigurationWhenTheGroupSearchFilterHasNoAccountDnPlaceholder() {
		for (String filter : new String[] { "(objectClass=groupOfNames)", "(member=0)", "(member={1})" }) {
			Map<String, Object> directory = withRoleMapping(directory(List.of(LDAPS_URL), false));
			directory.put("group-search-filter", filter);

			assertThat(selfHost.validate(List.of(directory))).as("the group search filter %s", filter).isFalse();
		}
	}

	@Test
	void validateRefusesTheConfigurationWhenItHasARoleMapWithoutAGroupSearch() {
		Map<String, Object> directory = withRoleMapping(directory(List.of(LDAPS_URL), false));
		directory.remove("group-search-base");
		directory.remove("group-search-filter");

		assertThat(selfHost.validate(List.of(directory))).isFalse();
	}

	@Test
	void validateRefusesTheConfigurationWhenItHasAGroupSearchWithoutARoleMap() {
		Map<String, Object> directory = withRoleMapping(directory(List.of(LDAPS_URL), false));
		directory.remove("role-map");

		assertThat(selfHost.validate(List.of(directory))).isFalse();
	}

	@Test
	void validateRefusesTheConfigurationWhenAGroupOfTheRoleMapIsNotADn() {
		for (String group : new String[] { "admins", "ldap://dir1.example.com/cn=admins,ou=groups,dc=example,dc=com" }) {
			Map<String, Object> directory = withRoleMapping(directory(List.of(LDAPS_URL), false));
			directory.put("role-map", List.of(roleMapItem(ADMINS_DN, "ADMIN"), roleMapItem(group, "MEMBER")));

			assertThat(selfHost.validate(List.of(directory))).as("the group %s", group).isFalse();
		}
	}

	@Test
	void validateRefusesTheConfigurationWhenARoleOfTheRoleMapIsNotAdminOrMember() {
		for (String role : new String[] { "OWNER", "admin", "Member", "ROLE_ADMIN" }) {
			Map<String, Object> directory = withRoleMapping(directory(List.of(LDAPS_URL), false));
			directory.put("role-map", List.of(roleMapItem(ADMINS_DN, "ADMIN"), roleMapItem(STAFF_DN, role)));

			assertThat(selfHost.validate(List.of(directory))).as("the role %s", role).isFalse();
		}
	}

	/**
	 * The LDAP configuration with role mapping: a group search below {@code ou=groups} with the filter
	 * {@code (member={0})}, and a role map that maps 1 group to {@code ADMIN} and 1 group to {@code MEMBER}.
	 */
	private static Map<String, Object> withRoleMapping(Map<String, Object> directory) {
		directory.put("group-search-base", "ou=groups,dc=example,dc=com");
		directory.put("group-search-filter", "(member={0})");
		directory.put("role-map", List.of(roleMapItem(ADMINS_DN, "ADMIN"), roleMapItem(STAFF_DN, "MEMBER")));
		return directory;
	}

	/** 1 item of a role map, as the JSON parser gives it. */
	private static Map<String, Object> roleMapItem(String group, String role) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("group", group);
		item.put("role", role);
		return item;
	}

	/** The example of each field of the list, by the name of the field, in the order of the fields. */
	private static Map<String, Object> examplesOf(SettingList list) {
		Map<String, Object> examples = new LinkedHashMap<>();
		list.fields().forEach(field -> examples.put(field.name(), field.example()));
		return examples;
	}

	/**
	 * An LDAP configuration of a change with each field, as the JSON parser gives it, with the default timeout and a
	 * new random bind password.
	 */
	private static Map<String, Object> directory(List<String> serverUrls, boolean plainLdap) {
		Map<String, Object> directory = new LinkedHashMap<>();
		directory.put("id", "corp");
		directory.put("server-urls", serverUrls);
		directory.put("bind-dn", "cn=reader,dc=example,dc=com");
		directory.put("bind-password", UUID.randomUUID().toString());
		directory.put("user-search-base", "ou=people,dc=example,dc=com");
		directory.put("user-search-filter", "(uid={0})");
		directory.put("username-attribute", "uid");
		directory.put("email-attribute", "mail");
		directory.put("plain-ldap", plainLdap);
		directory.put("timeout-seconds", 5);
		return directory;
	}

}
