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
