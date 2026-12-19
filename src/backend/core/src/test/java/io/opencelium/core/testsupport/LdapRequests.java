package io.opencelium.core.testsupport;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.testsupport.fake.FakeLdapDirectory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The save of the LDAP configuration through the settings API, as an installation admin does it, for a
 * full-application test with MockMvc. The save needs a session JWT of the default admin, so each save starts a session
 * of the default admin. The save binds once with the bind DN at the LDAP directory, so a test that counts the requests
 * of a login forgets the requests of the save first.
 */
public final class LdapRequests {

	/** The setting key of the LDAP configuration. */
	public static final String KEY = "ldap.directories";

	/** The bind DN of the LDAP configuration of the tests; each fake LDAP directory of a test accepts it. */
	public static final String BIND_DN = "cn=reader," + FakeLdapDirectory.BASE_DN;

	/** The user search filter of the LDAP configuration of the tests, unless a case gives another one. */
	public static final String UID_FILTER = "(uid={0})";

	/**
	 * The group search filter of an LDAP configuration with role mapping: it finds each group of the fake LDAP
	 * directory that has the DN of the LDAP account as a member.
	 */
	public static final String MEMBER_FILTER = "(member={0})";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private LdapRequests() {
	}

	/**
	 * An LDAP configuration of a change for the fake LDAP directory: its server URL with {@code ldap} and the
	 * plain-LDAP option, the bind DN {@link #BIND_DN}, the user search base {@link FakeLdapDirectory#PEOPLE_DN}, the
	 * user search filter {@link #UID_FILTER}, the username attribute {@code uid} and the email attribute {@code mail}.
	 * The timeout is the default.
	 *
	 * @param bindPassword the bind password that the fake LDAP directory accepts, from a generator of the test
	 * @return a map that a case can change before the save
	 */
	public static Map<String, Object> directory(FakeLdapDirectory directory, String bindPassword) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("id", "corp");
		item.put("server-urls", List.of(directory.url()));
		item.put("bind-dn", BIND_DN);
		item.put("bind-password", bindPassword);
		item.put("user-search-base", FakeLdapDirectory.PEOPLE_DN);
		item.put("user-search-filter", UID_FILTER);
		item.put("username-attribute", "uid");
		item.put("email-attribute", "mail");
		item.put("plain-ldap", true);
		return item;
	}

	/**
	 * The LDAP configuration with role mapping: the group search base {@link FakeLdapDirectory#GROUPS_DN}, the group
	 * search filter {@link #MEMBER_FILTER} and the role map.
	 *
	 * @param directory an LDAP configuration of a change, which the method changes
	 * @param roleMap   the items of the role map, each of {@link #roleMapItem}
	 * @return the same map, with the 3 fields of role mapping
	 */
	@SafeVarargs
	public static Map<String, Object> withRoleMapping(Map<String, Object> directory, Map<String, Object>... roleMap) {
		directory.put("group-search-base", FakeLdapDirectory.GROUPS_DN);
		directory.put("group-search-filter", MEMBER_FILTER);
		directory.put("role-map", List.of(roleMap));
		return directory;
	}

	/**
	 * 1 item of a role map, of an LDAP configuration or of an OIDC provider.
	 *
	 * @param group the group: the DN of a group of the LDAP directory, or a text of the group claim of an IdP
	 * @param role  the role that the group gives
	 */
	public static Map<String, Object> roleMapItem(String group, String role) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("group", group);
		item.put("role", role);
		return item;
	}

	/**
	 * Saves the LDAP configurations with a session of the default admin; without an item, the save deletes the LDAP
	 * configuration. The assertion fails when the settings API refuses the change.
	 */
	@SafeVarargs
	public static void save(MockMvcTester mvc, Map<String, Object>... directories) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody(KEY, JSON.writeValueAsString(List.of(directories))));
		assertThat(change).as("the save of the LDAP configuration").hasStatusOk();
	}

}
